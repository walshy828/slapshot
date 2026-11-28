import type { ComponentChildren } from "preact";
import { Icon } from "../icons";
import { PlayerSwitcher } from "./Shell";

/**
 * Page header. Tab pages show the wordmark (or a big title) with the player switcher; detail pages show a back
 * button and their title.
 */
export function TopBar({ title, back, action, sub }: { title?: string; back?: string; action?: ComponentChildren; sub?: string }) {
  const detail = back !== undefined;
  return (
    <header class={`topbar ${detail ? "detail" : ""}`}>
      {detail && (
        <a class="icon-btn" href={back || "#/"} aria-label="Back" onClick={(e) => {
          // Return to wherever the player came from when there's history, so back doesn't always mean home.
          if (sessionStorage.getItem("slapshot.nav")) {
            e.preventDefault();
            history.back();
          }
        }}>
          <Icon name="back" />
        </a>
      )}
      {title ? (
        <div class="grow">
          <h1>{title}</h1>
          {sub && <div class="sub">{sub}</div>}
        </div>
      ) : (
        <a class="brand grow" href="#/" aria-label="SlapShot home">
          <BrandMark />
          <span class="wordmark">SLAP<span>SHOT</span></span>
        </a>
      )}
      {action}
      {!detail && <PlayerSwitcher />}
    </header>
  );
}

/** A puck with a speed streak: the web app's mark. */
export function BrandMark({ size = 30 }: { size?: number }) {
  return (
    <svg width={size} height={size} viewBox="0 0 32 32" aria-hidden="true" class="brandmark">
      <rect width="32" height="32" rx="9" fill="url(#bm)" />
      <defs>
        <linearGradient id="bm" x1="0" y1="0" x2="1" y2="1">
          <stop offset="0" stop-color="#12406b" />
          <stop offset="1" stop-color="#050c17" />
        </linearGradient>
      </defs>
      <path d="M4 13h9M3 17h7M5 21h6" stroke="#5cc8ff" stroke-width="2" stroke-linecap="round" opacity=".8" />
      <ellipse cx="20" cy="15.5" rx="8" ry="3.4" fill="#0a0f17" stroke="#5cc8ff" stroke-width="1.6" />
      <path d="M12 15.5v3.2c0 1.9 3.6 3.4 8 3.4s8-1.5 8-3.4v-3.2" fill="#0a0f17" stroke="#5cc8ff" stroke-width="1.6" />
      <path d="M12.5 7.5l6 0" stroke="#ff4d5a" stroke-width="2" stroke-linecap="round" />
    </svg>
  );
}
