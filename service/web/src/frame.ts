/** One still from a video file, decoded by the browser, for confirming the net corners before upload. */
export interface Still {
  blob: Blob;
  url: string;
  width: number;
  height: number;
}

const wait = (target: EventTarget, event: string, ms: number) =>
  new Promise<void>((resolve, reject) => {
    const t = setTimeout(() => reject(new Error(`timed out waiting for ${event}`)), ms);
    target.addEventListener(event, () => { clearTimeout(t); resolve(); }, { once: true });
    target.addEventListener("error", () => { clearTimeout(t); reject(new Error("the browser can't read this video")); }, { once: true });
  });

/**
 * Seeks to `atS` seconds (or a third of the way in, for short clips) and draws that frame. iPhone Safari decodes
 * HEVC itself; a desktop browser without HEVC support rejects, and the server then finds the net on its own.
 */
export async function grabStill(file: File, atS = 0.4): Promise<Still> {
  const src = URL.createObjectURL(file);
  const v = document.createElement("video");
  v.muted = true;
  v.playsInline = true;
  v.preload = "auto";
  // Some mobile browsers only decode frames for videos in the document.
  v.style.cssText = "position:fixed;left:-10px;top:-10px;width:1px;height:1px;opacity:0;pointer-events:none";
  document.body.appendChild(v);
  try {
    v.src = src;
    await wait(v, "loadeddata", 15000);
    const t = Math.min(atS, (v.duration || 1) / 3);
    if (Math.abs(v.currentTime - t) > 0.01) {
      v.currentTime = t;
      await wait(v, "seeked", 15000);
    }
    // Let the seeked frame reach the decoder output before drawing it. A paused, hidden video may never present a
    // frame, so the callback is only waited for briefly.
    await new Promise<void>((r) => {
      setTimeout(r, 250);
      if ("requestVideoFrameCallback" in v) (v as any).requestVideoFrameCallback(() => r());
    });
    const w = v.videoWidth;
    const h = v.videoHeight;
    if (!w || !h) throw new Error("the video has no picture");
    const canvas = document.createElement("canvas");
    // Plenty for placing corners; keeps the upload to net detection small.
    const scale = Math.min(1, 1280 / Math.max(w, h));
    canvas.width = Math.round(w * scale);
    canvas.height = Math.round(h * scale);
    canvas.getContext("2d")!.drawImage(v, 0, 0, canvas.width, canvas.height);
    const blob = await new Promise<Blob>((resolve, reject) =>
      canvas.toBlob((b) => (b ? resolve(b) : reject(new Error("couldn't capture the frame"))), "image/jpeg", 0.88),
    );
    return { blob, url: URL.createObjectURL(blob), width: canvas.width, height: canvas.height };
  } finally {
    v.removeAttribute("src");
    v.load();
    v.remove();
    URL.revokeObjectURL(src);
  }
}
