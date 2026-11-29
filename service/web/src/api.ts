/** The server's web API. Field names follow the Android app. */

export type Shoots = "LEFT" | "RIGHT";
export type Surface = "SYNTHETIC" | "HARD_FLOOR" | "ICE";
export type Call = "GOAL" | "POST" | "CROSSBAR" | "MISS" | "UNKNOWN";
export type Units = "IMPERIAL" | "METRIC";

export interface Player {
  id: number;
  name: string;
  birthYear: number;
  position: string;
  shoots: Shoots;
  heightCm: number;
  weightKg: number;
  level: string;
  yearsPlaying: number;
  stickFlex: number | null;
  goal: string;
}
export type PlayerIn = Omit<Player, "id">;

export interface Settings {
  netWidthIn: number;
  netHeightIn: number;
  postIn: number;
  surface: Surface;
  distanceFt: number;
  cameraBehindFt: number;
  /** How heights and weights are shown and entered; players are stored in cm and kg either way. */
  units: Units;
}

export interface Me {
  signedIn: boolean;
  passwordRequired: boolean;
  version: string;
  pose: boolean;
  ai: boolean;
}

/** One shot after combining what was heard with what was tracked. */
export interface Shot {
  number: number;
  releaseMs: number | null;
  impactMs: number | null;
  call: Call;
  zone: string | null;
  miss: string | null;
  /** Inches from the left post and down from the crossbar. */
  netXIn: number | null;
  netYIn: number | null;
  netSigmaIn: number | null;
  mph: number | null;
  mphSource: "sound" | "tracking" | null;
  closeCall: boolean;
  heardRing: boolean;
}

export interface ShootingSession {
  id: number;
  playerId: number;
  createdAt: number;
  status: "processing" | "done" | "failed";
  error: string | null;
  progress: string | null;
  setup: {
    distanceFt: number;
    surface: Surface;
    net: { width_in: number; height_in: number; post_in: number };
    fileName?: string;
    shotType?: ShotType | null;
    target?: Target | null;
  };
  /** Accuracy against the picked target; null when none was picked, absent while processing or in lists. */
  accuracy?: SessionAccuracy | null;
  shots: number | null;
  goals: number | null;
  posts: number | null;
  misses: number | null;
  avgMph: number | null;
  maxMph: number | null;
  image: string | null;
  result?: {
    shots: Shot[];
    audio: { notes: string[]; cameraToNetFt: number | null };
    vision: { video: { fps: number; width: number; height: number }; warnings: string[] } | null;
  } | null;
}

export type ShotType = "WRIST" | "SNAP" | "SLAP";
export type Target = "ANY" | "TOP_LEFT" | "TOP_RIGHT" | "BOTTOM_LEFT" | "BOTTOM_RIGHT" | "FIVE_HOLE";

/** Average offset from the aim point (an aim fix) and scatter around that average (a motion fix), in inches. */
export interface BiasSpread {
  placed: number;
  biasRightIn: number;
  biasUpIn: number;
  biasIn: number;
  spreadIn: number;
  avgErrorIn: number;
}

export interface SessionAccuracy {
  target: Target;
  label: string;
  difficulty: number;
  judged: number;
  hits: number;
  hitPct: number | null;
  score: number | null;
  /** score × target difficulty, capped at 100. */
  weightedScore: number | null;
  /** Target zone in net inches: left, top (down from the crossbar), right, bottom. */
  box: [number, number, number, number];
  biasSpread: BiasSpread | null;
  tips: string[];
}
export type Trend = "IMPROVING" | "FLAT" | "DECLINING" | "NOT_ENOUGH_DATA";

export interface CategoryResult { key: string; score: number; note: string }
export interface Recommendation { priority: number; text: string; drill: string; categoryKey: string }
export interface PoseSummary {
  framesAnalyzed: number;
  framesWithPlayer: number;
  shots: { releaseMs: number; loadMs: number; finishMs: number; metrics: Record<string, number> }[];
  metrics: Record<string, number>;
}

export interface TechniqueSession {
  id: number;
  playerId: number;
  createdAt: number;
  status: "processing" | "done" | "failed";
  error: string | null;
  progress: string | null;
  shotType: ShotType;
  mode: "ai" | "local";
  surface: Surface;
  overall: number | null;
  model: string | null;
  videoUsable: boolean | null;
  shotsDetected: number | null;
  categories: Record<string, number>;
  result?: {
    analysis: {
      videoUsable: boolean;
      videoIssue: string;
      shotsDetected: number;
      summary: string;
      shots: { index: number; score: number; note: string }[];
      categories: CategoryResult[];
      strengths: string[];
      weaknesses: string[];
      recommendations: Recommendation[];
    };
    pose: PoseSummary | null;
    track: PoseTrack | null;
    notes: string[];
    rubricVersion: number;
  } | null;
  /** Replay copy of the clip, under /api/media. */
  video: string | null;
}

/** The skeleton per frame: image x/y × 1000 for 33 landmarks (-1 when hidden), plus both knee bends in degrees. */
export interface PoseTrack {
  aspect: number;
  shots: { releaseMs: number; loadMs: number; finishMs: number }[];
  frames: { t: number; xy: number[]; frontKnee: number; backKnee: number }[];
}

export interface Reference {
  categories: { key: string; label: string; criteria: string; checkpoints: Record<ShotType, string[]>; watch: Record<ShotType, string> }[];
  metrics: { key: string; label: string; unit: string; explain: string; ranges: Record<ShotType, [number, number]> }[];
}

export interface ShootingPoint {
  id: number;
  createdAt: number;
  shots: number | null;
  goals: number | null;
  posts: number | null;
  misses: number | null;
  avgMph: number | null;
  maxMph: number | null;
  scoredPct: number | null;
  target: Target | null;
  shotType: ShotType | null;
  targetScore: number | null;
  hitPct: number | null;
}

export interface Progress {
  shooting: {
    sessions: ShootingPoint[];
    accuracyTrend: Trend;
    speedTrend: Trend;
    targetTrend: Trend;
    targetAccuracy: { judged: number; hits: number; hitPct: number | null; biasSpread: BiasSpread | null; tips: string[] };
    summary: { tracked: number; goals: number; scoringPct: number | null; avgMph: number | null; tips: string[]; minShots: number };
    recentShots: Shot[];
    net: { width_in: number; height_in: number };
  };
  technique: { sessions: TechniqueSession[]; trends: Record<ShotType, Trend> };
}

export class ApiError extends Error {
  constructor(message: string, readonly status: number) {
    super(message);
  }
}

/** Called when the server says the session has ended, so the app can show the sign-in screen. */
let onSignedOut: () => void = () => {};
export function whenSignedOut(fn: () => void) {
  onSignedOut = fn;
}

async function request<T>(method: string, path: string, body?: unknown): Promise<T> {
  const init: RequestInit = { method, credentials: "same-origin", headers: {} };
  if (body instanceof FormData) init.body = body;
  else if (body !== undefined) {
    init.body = JSON.stringify(body);
    (init.headers as Record<string, string>)["Content-Type"] = "application/json";
  }
  let res: Response;
  try {
    res = await fetch(path, init);
  } catch {
    throw new ApiError("Can't reach the server. Check your connection.", 0);
  }
  if (res.status === 401 && path !== "/api/login") onSignedOut();
  if (!res.ok) throw new ApiError(await errorText(res), res.status);
  return res.status === 204 ? (undefined as T) : ((await res.json()) as T);
}

async function errorText(res: Response): Promise<string> {
  try {
    const data = await res.json();
    if (typeof data.detail === "string") return data.detail;
    if (Array.isArray(data.detail) && data.detail[0]?.msg) {
      const d = data.detail[0];
      return `${d.loc?.slice(-1)[0] ?? "Value"}: ${d.msg}`;
    }
  } catch {
    /* not JSON */
  }
  return `The server returned an error (${res.status}).`;
}

export const api = {
  me: () => request<Me>("GET", "/api/me"),
  login: (password: string) => request<{ signedIn: boolean }>("POST", "/api/login", { password }),
  logout: () => request<{ signedIn: boolean }>("POST", "/api/logout"),
  levels: () => request<{ key: string; label: string }[]>("GET", "/api/levels"),
  players: () => request<Player[]>("GET", "/api/players"),
  player: (id: number) => request<Player>("GET", `/api/players/${id}`),
  createPlayer: (p: PlayerIn) => request<Player>("POST", "/api/players", p),
  updatePlayer: (id: number, p: PlayerIn) => request<Player>("PUT", `/api/players/${id}`, p),
  deletePlayer: (id: number) => request<void>("DELETE", `/api/players/${id}`),
  settings: () => request<Settings>("GET", "/api/settings"),
  saveSettings: (s: Settings) => request<Settings>("PUT", "/api/settings", s),
  sessions: (playerId: number) => request<ShootingSession[]>("GET", `/api/players/${playerId}/shooting`),
  session: (id: number) => request<ShootingSession>("GET", `/api/shooting/${id}`),
  deleteSession: (id: number) => request<void>("DELETE", `/api/shooting/${id}`),
  techniqueSessions: (playerId: number) => request<TechniqueSession[]>("GET", `/api/players/${playerId}/technique`),
  technique: (id: number) => request<TechniqueSession>("GET", `/api/technique/${id}`),
  deleteTechnique: (id: number) => request<void>("DELETE", `/api/technique/${id}`),
  progress: (playerId: number) => request<Progress>("GET", `/api/players/${playerId}/progress`),
  reference: (() => {
    let cached: Promise<Reference> | null = null;
    return () => (cached ??= request<Reference>("GET", "/api/reference").catch((e) => { cached = null; throw e; }));
  })(),

  /** Uploads a side-view clip for a technique check, with progress. */
  uploadTechnique(file: File, playerId: number, shotType: ShotType, mode: "ai" | "local" | null, onProgress: (f: number) => void) {
    const form = new FormData();
    form.append("video", file, file.name || "clip.mov");
    form.append("playerId", String(playerId));
    form.append("shotType", shotType);
    if (mode) form.append("mode", mode);
    return upload<TechniqueSession>("/api/technique", form, onProgress);
  },

  /** Net corners proposed from one still frame, or null when no net was found. */
  async detectNet(still: Blob, s: Settings): Promise<number[] | null> {
    const form = new FormData();
    form.append("image", still, "still.jpg");
    form.append("net_width_in", String(s.netWidthIn));
    form.append("net_height_in", String(s.netHeightIn));
    form.append("post_in", String(s.postIn));
    const r = await request<{ found: boolean; corners?: string }>("POST", "/net/detect", form);
    return r.found && r.corners ? r.corners.split(",").map(Number) : null;
  },

  /** Uploads a behind-the-shooter clip with progress, returning the new session. */
  uploadShooting(
    file: File, playerId: number, corners: number[] | null, aim: { shotType: ShotType | null; target: Target | null },
    onProgress: (fraction: number) => void,
  ) {
    const form = new FormData();
    form.append("video", file, file.name || "clip.mov");
    form.append("playerId", String(playerId));
    if (aim.shotType) form.append("shotType", aim.shotType);
    if (aim.target) form.append("target", aim.target);
    if (corners) form.append("corners", corners.map((v) => v.toFixed(4)).join(","));
    return upload<ShootingSession>("/api/shooting", form, onProgress);
  },
};

/** POSTs a form with upload progress (fetch can't report it). */
function upload<T>(path: string, form: FormData, onProgress: (fraction: number) => void) {
  return new Promise<T>((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    xhr.open("POST", path);
    xhr.upload.onprogress = (e) => e.lengthComputable && onProgress(e.loaded / e.total);
    xhr.onload = () => {
      let data: any = null;
      try {
        data = JSON.parse(xhr.responseText);
      } catch {
        /* not JSON */
      }
      if (xhr.status === 202) return resolve(data as T);
      if (xhr.status === 401) onSignedOut();
      if (xhr.status === 413) return reject(new ApiError("The clip is too big for the server's upload limit (raise client_max_body_size in the proxy).", 413));
      reject(new ApiError(typeof data?.detail === "string" ? data.detail : `Upload failed (${xhr.status}).`, xhr.status));
    };
    xhr.onerror = () => reject(new ApiError("The upload was interrupted. Check your connection and try again.", 0));
    xhr.send(form);
  });
}

export const mediaUrl = (name: string) => `/api/media/${encodeURIComponent(name)}`;
