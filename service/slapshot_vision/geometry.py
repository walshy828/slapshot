"""Net geometry, camera pose from the net, puck trajectory fitting and shot classification.

World ("net") frame, metres: origin at the bottom-left inside corner of the goal opening as the shooter sees it,
X to the shooter's right along the goal line, Y up from the ice, Z out of the net toward the shooter.
"""
from __future__ import annotations

import math
from dataclasses import dataclass

import cv2
import numpy as np
from scipy.optimize import least_squares

IN = 0.0254
FT = 0.3048
MPS_TO_MPH = 2.236936
G = 9.80665

NET_W_IN = 72.0
NET_H_IN = 48.0
NET_W = NET_W_IN * IN
NET_H = NET_H_IN * IN
POST_R_IN = 2.375 / 2  # regulation posts are 2 3/8 in outside diameter
POST_R = POST_R_IN * IN
PUCK_R_IN = 1.5
PUCK_D = 3.0 * IN
PUCK_HALF_THICK = 0.5 * IN



@dataclass(frozen=True)
class Net:
    """Goal size. Home nets vary a lot, and the opening's size is what scales every distance and speed."""

    width_in: float = NET_W_IN
    height_in: float = NET_H_IN
    post_in: float = 2.375  # outside diameter of the posts and crossbar

    @staticmethod
    def parse(width_in: float | None, height_in: float | None, post_in: float | None) -> "Net":
        net = Net(width_in or NET_W_IN, height_in or NET_H_IN, post_in or 2.375)
        if not (24 <= net.width_in <= 96 and 18 <= net.height_in <= 72 and 0.25 <= net.post_in <= 4):
            raise ValueError("Net size must be 24-96 in wide, 18-72 in high, with 0.25-4 in posts.")
        return net

    @property
    def W(self) -> float:
        return self.width_in * IN

    @property
    def H(self) -> float:
        return self.height_in * IN

    @property
    def post_r_in(self) -> float:
        return self.post_in / 2

    @property
    def opening_3d(self) -> np.ndarray:
        """Inside corners of the opening. Corner order everywhere: TL, TR, BR, BL (matches the app's NetCorners)."""
        W, H = self.W, self.H
        return np.array([[0, H, 0], [W, H, 0], [W, 0, 0], [0, 0, 0]], dtype=np.float64)

    @property
    def centerline_3d(self) -> np.ndarray:
        """Centre lines of the posts and crossbar, which is what colour detection finds."""
        W, H, r = self.W, self.H, self.post_r_in * IN
        return np.array([[-r, H + r, 0], [W + r, H + r, 0], [W + r, 0, 0], [-r, 0, 0]], dtype=np.float64)

    def to_json(self) -> dict:
        return {"width_in": self.width_in, "height_in": self.height_in, "post_in": self.post_in}


REGULATION = Net()
OPENING_3D = REGULATION.opening_3d
CENTERLINE_3D = REGULATION.centerline_3d
GRAVITY = np.array([0.0, -G, 0.0])
SPEED_OF_SOUND = 343.0
PLANE_SIGMA_M = 0.15


def intrinsics(width: int, height: int, fov_long_deg: float = 66.0, focal_px: float | None = None) -> np.ndarray:
    """Pinhole intrinsics. `fov_long_deg` is the field of view along the longer side of the frame."""
    f = focal_px if focal_px else (max(width, height) / 2) / math.tan(math.radians(fov_long_deg) / 2)
    return np.array([[f, 0, width / 2], [0, f, height / 2], [0, 0, 1]], dtype=np.float64)


@dataclass
class Camera:
    K: np.ndarray
    R: np.ndarray  # world -> camera
    t: np.ndarray
    width: int
    height: int
    reproj_px: float = 0.0
    net: Net = REGULATION

    @property
    def position(self) -> np.ndarray:
        return -self.R.T @ self.t

    def project(self, pts: np.ndarray) -> np.ndarray:
        """World points (N,3) -> pixels (N,2)."""
        pc = np.atleast_2d(pts) @ self.R.T + self.t
        uv = pc @ self.K.T
        return uv[:, :2] / uv[:, 2:3]

    def depth(self, pts: np.ndarray) -> np.ndarray:
        return (np.atleast_2d(pts) @ self.R.T + self.t)[:, 2]

    def puck_px(self, pts: np.ndarray) -> np.ndarray:
        """Apparent puck diameter in pixels at each world point."""
        return self.K[0, 0] * PUCK_D / np.maximum(self.depth(pts), 0.1)


def solve_camera(corners_px: np.ndarray, K: np.ndarray, width: int, height: int, net: Net = REGULATION) -> Camera | None:
    """Camera pose from the four inside corners of the goal opening (pixels, TL TR BR BL)."""
    img = np.asarray(corners_px, dtype=np.float64).reshape(4, 2)
    try:
        n, rvecs, tvecs, errs = cv2.solvePnPGeneric(net.opening_3d, img, K, None, flags=cv2.SOLVEPNP_IPPE)
    except cv2.error:
        return None
    best = None
    for i in range(n):
        R, _ = cv2.Rodrigues(rvecs[i])
        t = np.asarray(tvecs[i], dtype=np.float64).reshape(3)
        cam = Camera(K, R, t, width, height, float(np.ravel(errs[i])[0]), net)
        pos = cam.position
        if pos[2] <= 0:  # the camera must be on the shooter's side of the goal line
            continue
        # A planar target has two candidate poses; prefer the one with the camera above the ice.
        penalty = cam.reproj_px + (0 if pos[1] > -0.2 else 100)
        if best is None or penalty < best[0]:
            best = (penalty, cam)
    return best[1] if best else None


def opening_from_centerline(center_px: np.ndarray, net: Net = REGULATION) -> np.ndarray:
    """Inside corners of the opening, given the detected post/crossbar centre-line corners (pixels)."""
    H, _ = cv2.findHomography(net.centerline_3d[:, :2], np.asarray(center_px, dtype=np.float64))
    return cv2.perspectiveTransform(net.opening_3d[:, :2].reshape(-1, 1, 2), H).reshape(4, 2)


# ---------------------------------------------------------------------------------------------------------------
# Trajectory models. Both are linear in their parameters: P(tau) = B(tau) q + c(tau).
#   "air": free flight under gravity, q = (p0, v0), 6 parameters.
#   "ice": sliding flat on the ice, q = (x0, z0, vx, vz), 4 parameters.
# Because projection is p ~ K (R P + t), each observation gives two equations linear in q, so a track can be solved
# in closed form from 3 (air) or 2 (ice) observations. Gravity is what gives a single camera the depth scale in air.
# ---------------------------------------------------------------------------------------------------------------

MODEL_PARAMS = {"air": 6, "ice": 4}
MIN_SAMPLES = {"air": 3, "ice": 2}


def _basis(model: str, tau: np.ndarray) -> tuple[np.ndarray, np.ndarray]:
    n = len(tau)
    if model == "air":
        B = np.zeros((n, 3, 6))
        for k in range(3):
            B[:, k, k] = 1
            B[:, k, 3 + k] = tau
        c = 0.5 * tau[:, None] ** 2 * GRAVITY[None, :]
    else:
        B = np.zeros((n, 3, 4))
        B[:, 0, 0] = 1
        B[:, 0, 2] = tau
        B[:, 2, 1] = 1
        B[:, 2, 3] = tau
        c = np.tile(np.array([0.0, PUCK_HALF_THICK, 0.0]), (n, 1))
    return B, c


def positions(model: str, q: np.ndarray, tau: np.ndarray) -> np.ndarray:
    B, c = _basis(model, np.atleast_1d(np.asarray(tau, dtype=np.float64)))
    return B @ q + c


def velocity(model: str, q: np.ndarray, tau: float) -> np.ndarray:
    if model == "air":
        return q[3:6] + GRAVITY * tau
    return np.array([q[2], 0.0, q[3]])


def fit_linear(model: str, cam: Camera, tau: np.ndarray, uv: np.ndarray) -> np.ndarray | None:
    """Closed-form least squares for the trajectory parameters from pixel observations."""
    tau = np.asarray(tau, dtype=np.float64)
    uv = np.asarray(uv, dtype=np.float64)
    if len(tau) < MIN_SAMPLES[model]:
        return None
    xn = (uv[:, 0] - cam.K[0, 2]) / cam.K[0, 0]
    yn = (uv[:, 1] - cam.K[1, 2]) / cam.K[1, 1]
    a1 = cam.R[0][None, :] - xn[:, None] * cam.R[2][None, :]
    a2 = cam.R[1][None, :] - yn[:, None] * cam.R[2][None, :]
    b1 = -(cam.t[0] - xn * cam.t[2])
    b2 = -(cam.t[1] - yn * cam.t[2])
    B, c = _basis(model, tau)
    A = np.concatenate([np.einsum("nk,nkj->nj", a1, B), np.einsum("nk,nkj->nj", a2, B)])
    b = np.concatenate([b1 - np.einsum("nk,nk->n", a1, c), b2 - np.einsum("nk,nk->n", a2, c)])
    q, *_ = np.linalg.lstsq(A, b, rcond=None)
    return q if np.all(np.isfinite(q)) else None


def reproject(model: str, cam: Camera, q: np.ndarray, tau: np.ndarray) -> np.ndarray:
    return cam.project(positions(model, q, tau))


def refine(
    model: str, cam: Camera, q0: np.ndarray, tau: np.ndarray, uv: np.ndarray, plane_tau: float | None = None
) -> tuple[np.ndarray, np.ndarray, float]:
    """Minimises pixel error. Returns parameters, their covariance and the RMS residual in pixels.

    `plane_tau` is an independently known moment the puck reached the goal plane (the impact sound). It pins the
    depth, which is the one thing a single camera measures poorly.
    """
    tau = np.asarray(tau, dtype=np.float64)
    uv = np.asarray(uv, dtype=np.float64)

    def pixels(q):
        return (reproject(model, cam, q, tau) - uv).ravel()

    def resid(q):
        r = pixels(q)
        if plane_tau is None:
            return r
        # 0.15 m off the plane (about 5 ms of flight) costs the same as one pixel on every sighting would.
        z = positions(model, q, np.array([plane_tau]))[0, 2]
        return np.append(r, z / PLANE_SIGMA_M * math.sqrt(len(tau)) * 0.5)

    sol = least_squares(resid, q0, loss="soft_l1", f_scale=2.0, x_scale="jac", max_nfev=60)
    r = pixels(sol.x)
    dof = max(1, r.size - len(q0))
    sigma2 = max(float(r @ r) / dof, 0.25)  # never claim better than half a pixel
    try:
        cov = np.linalg.inv(sol.jac.T @ sol.jac) * sigma2
    except np.linalg.LinAlgError:
        cov = np.full((len(q0), len(q0)), np.inf)
    return sol.x, cov, float(np.sqrt(np.mean(r**2)))


def plausible(model: str, cam: Camera, q: np.ndarray, tau_lo: float, tau_hi: float) -> bool:
    """Cheap physical sanity checks used to reject random-sample fits."""
    v = velocity(model, q, tau_lo)
    speed = float(np.linalg.norm(v))
    if not (3.0 <= speed <= 60.0) or v[2] > -2.0:  # must travel toward the goal line at a puck-like speed
        return False
    p = positions(model, q, np.array([tau_lo, tau_hi]))
    cam_z = cam.position[2]
    if p[0, 2] > cam_z + 1.0 or p[0, 2] < -1.0 or p[1, 2] < -6.0:
        return False
    if abs(p[0, 0] - cam.net.W / 2) > 12.0:
        return False
    if model == "air":
        mid = positions(model, q, np.linspace(tau_lo, tau_hi, 5))
        if mid[:, 1].min() < -0.25 or mid[:, 1].max() > 3.5:
            return False
    return True


@dataclass
class Derived:
    plane_tau: float
    net_x_in: float  # inches from the left post, along the goal line
    net_up_in: float  # inches above the ice
    release_tau: float
    release_xyz: np.ndarray
    speed_mps: float
    elevation_deg: float
    azimuth_deg: float  # + is toward the shooter's right


def derive(model: str, q: np.ndarray, first_tau: float) -> Derived | None:
    """Where and when the fitted path crosses the goal plane, and the launch conditions."""
    v0 = velocity(model, q, 0.0)
    z0 = positions(model, q, np.array([0.0]))[0, 2]
    if v0[2] >= -1e-6:
        return None
    plane_tau = -z0 / v0[2]
    cross = positions(model, q, np.array([plane_tau]))[0]

    release_tau = first_tau
    if model == "air":
        # Back up to where the path leaves the ice, if that is shortly before the first sighting.
        a, b, c = -0.5 * G, q[4], q[1] - PUCK_HALF_THICK
        disc = b * b - 4 * a * c
        if disc >= 0:
            root = (-b + math.sqrt(disc)) / (2 * a)  # the earlier root (a < 0)
            if first_tau - 0.6 <= root <= first_tau:
                release_tau = root
    rel = positions(model, q, np.array([release_tau]))[0]
    v = velocity(model, q, release_tau)
    speed = float(np.linalg.norm(v))
    return Derived(
        plane_tau=float(plane_tau),
        net_x_in=float(cross[0] / IN),
        net_up_in=float(cross[1] / IN),
        release_tau=float(release_tau),
        release_xyz=rel,
        speed_mps=speed,
        elevation_deg=math.degrees(math.atan2(v[1], math.hypot(v[0], v[2]))),
        azimuth_deg=math.degrees(math.atan2(v[0], -v[2])),
    )


def derived_sigmas(model: str, q: np.ndarray, cov: np.ndarray, first_tau: float) -> dict[str, float]:
    """One-sigma uncertainty of speed and placement, propagated from the fit covariance."""

    def f(x):
        d = derive(model, x, first_tau)
        return np.array([d.speed_mps, d.net_x_in, d.net_up_in]) if d else np.full(3, np.nan)

    base = f(q)
    J = np.zeros((3, len(q)))
    for i in range(len(q)):
        h = 1e-4 * max(1.0, abs(q[i]))
        dq = q.copy()
        dq[i] += h
        J[:, i] = (f(dq) - base) / h
    if not np.all(np.isfinite(J)) or not np.all(np.isfinite(cov)):
        return {"speed_mps": float("nan"), "net_x_in": float("nan"), "net_y_in": float("nan")}
    s = np.sqrt(np.maximum(np.diag(J @ cov @ J.T), 0))
    return {"speed_mps": float(s[0]), "net_x_in": float(s[1]), "net_y_in": float(s[2])}


def zone(net_x_in: float, net_up_in: float, net: Net = REGULATION) -> str:
    """3 x 3 target grid over the opening, named from the shooter's view."""
    col = ("left", "center", "right")[min(2, max(0, int(net_x_in // (net.width_in / 3))))]
    row = ("bottom", "middle", "top")[min(2, max(0, int(net_up_in // (net.height_in / 3))))]
    return f"{row}-{col}"


def classify(net_x_in: float, net_up_in: float, net: Net = REGULATION) -> dict:
    """Goal, post, crossbar or miss from where the puck centre crosses the goal plane.

    `margin_in` is how far the call is from flipping: positive distances are clear calls, small ones are close.
    """
    x, y = net_x_in, net_up_in
    NET_W_IN, NET_H_IN, POST_R_IN = net.width_in, net.height_in, net.post_r_in
    reach = PUCK_R_IN + POST_R_IN  # puck edge touches the iron when its centre is this close to the bar centre line
    left_bar, right_bar, cross_bar = -POST_R_IN, NET_W_IN + POST_R_IN, NET_H_IN + POST_R_IN

    inside_x = PUCK_R_IN <= x <= NET_W_IN - PUCK_R_IN
    inside_y = y <= NET_H_IN - PUCK_R_IN
    if inside_x and inside_y:
        margin = min(x - PUCK_R_IN, NET_W_IN - PUCK_R_IN - x, NET_H_IN - PUCK_R_IN - y)
        return {"outcome": "GOAL", "zone": zone(x, y, net), "miss": None, "margin_in": round(margin, 1)}

    below_bar = y <= cross_bar + reach
    hits_left = abs(x - left_bar) <= reach and below_bar
    hits_right = abs(x - right_bar) <= reach and below_bar
    hits_cross = abs(y - cross_bar) <= reach and left_bar - reach <= x <= right_bar + reach
    if hits_left or hits_right or hits_cross:
        outcome = "CROSSBAR" if hits_cross and not (hits_left or hits_right) else "POST"
        d = min(
            abs(x - left_bar) if hits_left else 99, abs(x - right_bar) if hits_right else 99, abs(y - cross_bar) if hits_cross else 99
        )
        zx = min(max(x, 0.0), NET_W_IN - 0.01)
        zy = min(max(y, 0.0), NET_H_IN - 0.01)
        return {"outcome": outcome, "zone": zone(zx, zy, net), "miss": None, "margin_in": round(reach - d, 1)}

    parts = []
    if y > cross_bar + reach:
        parts.append("HIGH")
    if x < left_bar - reach:
        parts.append("WIDE_LEFT")
    elif x > right_bar + reach:
        parts.append("WIDE_RIGHT")
    dx = max(left_bar - reach - x, x - right_bar - reach, 0)
    dy = max(y - cross_bar - reach, 0)
    return {"outcome": "MISS", "zone": None, "miss": "_".join(parts) or "WIDE", "margin_in": round(math.hypot(dx, dy), 1)}
