/** Line icons, the same art as the Android app's drawables (24 × 24, 2px strokes), plus a few web-only ones. */
const PATHS = {
  rink: ["M7,4H17A4,4 0,0 1,21 8V16A4,4 0,0 1,17 20H7A4,4 0,0 1,3 16V8A4,4 0,0 1,7 4ZM12,4V20", "M12,12m-2.6,0a2.6,2.6 0,1 1,5.2 0a2.6,2.6 0,1 1,-5.2 0"],
  history: ["M3.5,12A8.5,8.5 0,1 0,6 6M3,3.5V7.5H7", "M12,7.5V12L15,14"],
  progress: ["M3,20H21M4,16L9,11L13,14L20,6M15.5,6H20V10.5"],
  settings: ["M4,6H11M15,6H20M4,12H6M10,12H20M4,18H13M17,18H20", "M13,6m-2,0a2,2 0,1 1,4 0a2,2 0,1 1,-4 0M8,12m-2,0a2,2 0,1 1,4 0a2,2 0,1 1,-4 0M15,18m-2,0a2,2 0,1 1,4 0a2,2 0,1 1,-4 0"],
  stick: ["M16,2.5L8.5,17.5Q7.8,19 6,19H3.5", "M17,20m-3,0a3,1.4 0,1 1,6 0a3,1.4 0,1 1,-6 0"],
  net: ["M3,19H21M5,19V8Q5,6 7,6H17Q19,6 19,8V19", "M9.5,6V19M14.5,6V19M5,10.5H19M5,15H19"],
  target: ["M12,12m-8,0a8,8 0,1 1,16 0a8,8 0,1 1,-16 0M12,12m-3.5,0a3.5,3.5 0,1 1,7 0a3.5,3.5 0,1 1,-7 0M12,1.5V5M12,19V22.5M1.5,12H5M19,12H22.5"],
  trophy: ["M8,4H16V9A4,4 0,0 1,8 9ZM8,6H5Q5,10 8.5,10.5M16,6H19Q19,10 15.5,10.5M12,13V17M8.5,20H15.5L14.5,17H9.5Z"],
  bolt: ["M13,2.5L5,13.5H11L10,21.5L18.5,10H12.5Z"],
  video: ["M5,6H14A2,2 0,0 1,16 8V16A2,2 0,0 1,14 18H5A2,2 0,0 1,3 16V8A2,2 0,0 1,5 6ZM16,10.5L21,7.5V16.5L16,13.5"],
  play: ["M8,5.5V18.5L18.5,12Z"],
  compare: ["M7,4V20M7,4L3.5,7.5M7,4L10.5,7.5M17,20V4M17,20L13.5,16.5M17,20L20.5,16.5"],
  check: ["M5,12.5L10,17.5L19,7"],
  chevron: ["M9,5L16,12L9,19"],
  back: ["M15,5L8,12L15,19"],
  down: ["M5,9L12,16L19,9"],
  add: ["M12,5V19M5,12H19"],
  edit: ["M4,20H8L19,9L15,5L4,16ZM13,7L17,11"],
  trash: ["M4,7H20M9,7V4.5H15V7M6.5,7L7.5,20H16.5L17.5,7M10,11V16M14,11V16"],
  shield: ["M12,3L19,6V11.5Q19,17.5 12,21Q5,17.5 5,11.5V6ZM9,12L11.2,14.2L15.5,9.8"],
  close: ["M6,6L18,18M18,6L6,18"],
  flame: ["M12,21.5C8,21.5 5.5,18.8 5.5,15.4C5.5,11.6 9,9.6 9.6,5.5C11.8,7 12.6,9.2 12.4,11.2C13.6,10.6 14.4,9.4 14.6,8C17,10 18.5,12.6 18.5,15.4C18.5,18.8 16,21.5 12,21.5Z", "M12,21.5C10.4,21.5 9.4,20.3 9.4,18.9C9.4,17.2 11,16.4 11.4,14.6C12.9,15.6 14.6,17 14.6,18.9C14.6,20.3 13.6,21.5 12,21.5Z"],
  calendar: ["M5,5H19A1.5,1.5 0,0 1,20.5 6.5V19A1.5,1.5 0,0 1,19 20.5H5A1.5,1.5 0,0 1,3.5 19V6.5A1.5,1.5 0,0 1,5 5ZM3.5,10H20.5M8,3V7M16,3V7"],
  book: ["M4,5.5Q8,3.5 12,6Q16,3.5 20,5.5V19Q16,17 12,19.5Q8,17 4,19Z", "M12,6V19.5"],
  up: ["M12,19V5M6,11L12,5L18,11"],
  upload: ["M12,16V4M7,9L12,4L17,9M4,15V19A1.5,1.5 0,0 0,5.5 20.5H18.5A1.5,1.5 0,0 0,20 19V15"],
  info: ["M12,12m-9,0a9,9 0,1 1,18 0a9,9 0,1 1,-18 0", "M12,11V16.5M12,7.6V7.5"],
  puck: ["M3.5,9.5C3.5,7.6 7.3,6 12,6C16.7,6 20.5,7.6 20.5,9.5V14.5C20.5,16.4 16.7,18 12,18C7.3,18 3.5,16.4 3.5,14.5Z", "M3.5,9.5C3.5,11.4 7.3,13 12,13C16.7,13 20.5,11.4 20.5,9.5"],
  lock: ["M7,11V8A5,5 0,0 1,17 8V11M6,11H18A1,1 0,0 1,19 12V19.5A1,1 0,0 1,18 20.5H6A1,1 0,0 1,5 19.5V12A1,1 0,0 1,6 11Z"],
} as const;

export type IconName = keyof typeof PATHS;

export function Icon({ name, size = 22, class: cls, title }: { name: IconName; size?: number; class?: string; title?: string }) {
  return (
    <svg
      class={`icon ${cls ?? ""}`} width={size} height={size} viewBox="0 0 24 24" fill="none" stroke="currentColor"
      stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden={title ? undefined : "true"} role={title ? "img" : undefined}
    >
      {title && <title>{title}</title>}
      {PATHS[name].map((d) => <path d={d} />)}
    </svg>
  );
}

/** Jersey colours a player keeps from their id, as in the app. */
const JERSEYS = ["#2f7cf6", "#e5484d", "#2fbf71", "#f5a524", "#8e6cf0", "#16b5c9", "#ec5fa8"];
export const jerseyColor = (id: number) => JERSEYS[((id % JERSEYS.length) + JERSEYS.length) % JERSEYS.length];

export const initials = (name: string) =>
  name.trim().split(/\s+/).filter(Boolean).slice(0, 2).map((w) => w[0].toUpperCase()).join("") || "?";

/** Player avatar shaped like a hockey jersey with their initials across the chest. */
export function Jersey({ name, id, size = 40 }: { name: string; id: number; size?: number }) {
  const c = jerseyColor(id);
  return (
    <svg class="jersey" width={size} height={size} viewBox="0 0 100 100" role="img" aria-label={name}>
      <path d="M36,10 Q50,20 64,10 L86,18 L99,44 L82,52 L78,44 L78,92 L22,92 L22,44 L18,52 L1,44 L14,18 Z" fill={c} />
      <path d="M36,10 Q50,20 64,10" fill="none" stroke="rgba(255,255,255,.85)" stroke-width="4" />
      <line x1="22" y1="80" x2="78" y2="80" stroke="rgba(255,255,255,.85)" stroke-width="4.5" />
      <line x1="6" y1="36" x2="20" y2="43" stroke="rgba(255,255,255,.85)" stroke-width="4" />
      <line x1="94" y1="36" x2="80" y2="43" stroke="rgba(255,255,255,.85)" stroke-width="4" />
      <text x="50" y="60" text-anchor="middle" dominant-baseline="central" fill="#fff" font-size="30" font-weight="800" class="board">
        {initials(name)}
      </text>
    </svg>
  );
}
