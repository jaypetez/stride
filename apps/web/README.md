# @stride/web

Vite + React dashboard for Stride. Consumes the HTTP API via Hono's typed `hc`
RPC client (`src/api.ts`), so request/response types come straight from the API's
exported `AppType` — no hand-maintained interfaces. Pace/duration formatting is
reused from `@stride/core/science` (a pure, browser-safe subpath).

## Run

```bash
pnpm --filter @stride/web dev   # http://localhost:5173 (demo mode by default)
```

The dashboard reads everything (demo data included) from the API, so run it too
(`pnpm --filter @stride/api dev`, offline for demo mode); the dev server proxies
`/api` to it. Set `VITE_API_BASE` to point at a non-default API origin.

## Sections (NAV-010)

Four sections behind hash routes (`src/routes.ts`, no router dependency), per the
tab map in [`docs/design/progress.md`](../../docs/design/progress.md) §5:
`#today` (check-in, form, next workout, readiness, last run), `#plan` (plan,
paces, race-day pacing), `#progress` (trends, runs, records) and `#you` (data
mode, Methods, licences). An empty hash is Today. A side nav from 840 px up and
a bottom bar below it; only the visible section mounts, so only its cards fetch.
Old links (`#shoes`, `#paces`, `#progress-<metric>`, …) are rewritten with
`history.replaceState` and anything unknown opens Today. The header (data mode,
theme) and the footer's "Powered by Strava" stay on every section.

## Progress hub (NAV-011)

`#progress` opens with the metric tiles from `GET /metrics` in their four fixed
groups (Form and load, Body, Performance, History), per
[`docs/design/progress.md`](../../docs/design/progress.md) §1–2. Each tile is one
link with one spoken label; every word and number on it is the engine's (core
`metricHubView`). A tile opens `#progress/metric/<id>` (`GET /metrics/:id`): the
headline, a 4w / 3m / 1y / All range switch (native radios, 3m by default, kept
per metric for the session), the range's series with core's text summary and a
table toggle, "What it means", "How Stride works it out" with the Methods link,
the existing card that belongs to the metric (PMC, weekly volume, zones, VDOT,
predictions, calendar, paces) and the related tiles.

NAV-012: an Overview / Runs / Records tab list sits above the views (arrow
keys and Home / End move and select; the view is in the hash: `#progress`,
`#progress/runs`, `#progress/records`). Runs is the activities list; a run's
name opens `#progress/runs/<id>` (old links: `#runs-<id>`) with its summary and
route from `GET /activities/:id`. Records holds personal records, races
(confirm / reject) and shoes. The cards moved; they were not rewritten.

## Test

```bash
pnpm --filter @stride/web test                             # Vitest + Testing Library (happy-dom)
pnpm --filter @stride/web exec playwright install chromium # once
pnpm --filter @stride/web e2e                              # Playwright + axe-core
```

`e2e` starts the real API on `:8720` (offline demo, pinned `STRIDE_NOW`, an empty
temp store for "My data") and Vite on `:5173`, then asserts demo data renders,
red-flag notes raise STOP/WARN alerts, and axe finds no serious or critical
violations in any view (light and dark). Locally it reuses servers already
running on those ports; in CI (`CI=true`) it never does, retries twice, records a
trace on the first retry, and CI uploads `playwright-report/` on failure.

## Design system (RACE-002)

The look is built on the "Night track" brand kit in `assets/brand/`:

- **Tokens:** `src/theme/tokens.css` is generated from `assets/brand/tokens.json`
  by `src/theme/tokens.ts`; `src/theme/tokens.test.ts` fails on drift. Regenerate
  with `pnpm --filter @stride/web tokens`. Never hand-edit `tokens.css`.
- **Themes:** Night track (dark) is the base theme, with a matching light theme.
  The header toggle (system / dark / light) persists to `localStorage`
  (`stride-theme`) and sets `data-theme` on `<html>`; an inline script in
  `index.html` applies the stored choice before first paint.
- **Fonts:** Inter and Barlow Condensed WOFF2 are bundled from `assets/brand/fonts`
  (`src/fonts.css`, `font-display: swap`). No font CDN.
- **Icons and art:** `components/Icon.tsx` inlines the vendored Phosphor SVGs
  (decorative = `aria-hidden`, `label` = `role="img"`); empty states use the
  Fluent Emoji art. `public/` favicons are byte-identical copies of the brand kit.
- **Building blocks:** `Card`, `StatTile`/`StatGrid` (hero numbers), `Skeleton`
  (loading placeholders: `role="status"` + `aria-busy`) and `ThemeToggle`.
  Motion respects `prefers-reduced-motion`.

## Safety and accessibility

- Coach output (`/next`, `/analyze`, `/plan`) always shows its `disclaimer`, and
  any safety `flags` render above the result as `role="alert"` banners: STOP
  first, then warnings. The "How do you feel today?" check-in sends a `note`
  that core screens for red flags, like the CLI's `--note`.
- Text colours meet WCAG AA 4.5:1 in both colour schemes; the PMC chart has a
  `<desc>`, axis labels, dashed/dotted series and a visually hidden data table.

## Strava attribution — compliance TODO

Per Strava's brand guidelines (GOAL §4), any UI displaying Strava data must show a
compliant **"Powered by Strava"** badge and **"View on Strava"** deep links
(Strava orange `#FC5200`; in light mode the "View on Strava" link text uses
the darker `#C2410C`, bold and underlined, to meet WCAG AA contrast), kept
distinct from and no more prominent than our own brand.

The current `components/PoweredByStrava.tsx` is a **self-contained styled
placeholder** (orange pill, exact required text, no fabricated Strava logo mark).

- [ ] **Before any public / hosted deployment:** replace the placeholder with the
      official **"Powered by Strava"** raster badge from Strava's brand assets
      (<https://developers.strava.com/guidelines/>). Do not recreate Strava's logo
      by hand.
