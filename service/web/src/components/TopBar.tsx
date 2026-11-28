import type { ComponentChildren } from "preact";

/** Page title with a back button, or the wordmark on the home page. */
export function TopBar({ title, back, action }: { title?: string; back?: string; action?: ComponentChildren }) {
  return (
    <header class="topbar">
      {back !== undefined && (
        <a class="icon-btn" href={back || "#/"} aria-label="Back">
          ‹
        </a>
      )}
      {title ? (
        <h1>{title}</h1>
      ) : (
        <div class="wordmark">
          SLAP<span>SHOT</span>
        </div>
      )}
      {action}
    </header>
  );
}
