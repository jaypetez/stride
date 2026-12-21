import { type KeyboardEvent, useRef } from 'react';

export type ProgressView = 'overview' | 'runs' | 'records';

export const PROGRESS_VIEWS: { view: ProgressView; label: string; path: string }[] = [
  { view: 'overview', label: 'Overview', path: 'progress' },
  { view: 'runs', label: 'Runs', path: 'progress/runs' },
  { view: 'records', label: 'Records', path: 'progress/records' },
];

/** The tab panel the switch controls (rendered by App below the tabs). */
export const PROGRESS_PANEL_ID = 'progress-panel';
export const progressTabId = (view: ProgressView) => `progress-tab-${view}`;

/**
 * NAV-012: Progress's Overview / Runs / Records switch (docs/design/progress.md
 * §5). An ARIA tab list: one tab in the tab order, arrow keys (and Home / End)
 * move to the next tab and select it, and the selected view lives in the hash
 * (`#progress`, `#progress/runs`, `#progress/records`), so Back, Forward and a
 * reload keep it.
 */
export function ProgressTabs({
  selected,
  onSelect,
}: {
  selected: ProgressView;
  onSelect: (path: string) => void;
}) {
  const refs = useRef<(HTMLButtonElement | null)[]>([]);
  const onKey = (e: KeyboardEvent, i: number) => {
    const n = PROGRESS_VIEWS.length;
    const to =
      e.key === 'ArrowRight'
        ? (i + 1) % n
        : e.key === 'ArrowLeft'
          ? (i - 1 + n) % n
          : e.key === 'Home'
            ? 0
            : e.key === 'End'
              ? n - 1
              : -1;
    if (to < 0) return;
    e.preventDefault();
    refs.current[to]?.focus();
    const next = PROGRESS_VIEWS[to];
    if (next) onSelect(next.path);
  };
  return (
    <div className="progress-tabs" role="tablist" aria-label="Progress views">
      {PROGRESS_VIEWS.map((t, i) => {
        const on = t.view === selected;
        return (
          <button
            key={t.view}
            ref={(el) => {
              refs.current[i] = el;
            }}
            id={progressTabId(t.view)}
            type="button"
            role="tab"
            aria-selected={on}
            aria-controls={PROGRESS_PANEL_ID}
            tabIndex={on ? 0 : -1}
            className={on ? 'active' : ''}
            data-testid={`progress.tab.${t.view}`}
            onClick={() => onSelect(t.path)}
            onKeyDown={(e) => onKey(e, i)}
          >
            {t.label}
          </button>
        );
      })}
    </div>
  );
}
