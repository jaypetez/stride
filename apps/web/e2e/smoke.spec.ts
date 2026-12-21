import { expect, type Page, test } from '@playwright/test';

/** The `<section>` card that owns the given h2 heading. */
const card = (page: Page, name: string) =>
  page.locator('section.card').filter({ has: page.getByRole('heading', { level: 2, name }) });

test('renders the dashboard shell', async ({ page }) => {
  await page.goto('/');
  await expect(page.getByRole('heading', { name: /Stride/ })).toBeVisible();
  // Demo mode is the default; the "Next workout" card should have a heading.
  await expect(page.getByRole('heading', { name: 'Next workout' })).toBeVisible();
});

test('renders real demo data from the API', async ({ page }) => {
  await page.goto('/');

  // Current form: PMC stats come from GET /pmc?demo=true.
  await expect(card(page, 'Current form').getByText('Fitness (CTL)')).toBeVisible();

  // Next workout: a TSS chip, the safety disclaimer, and no "API unavailable".
  const next = card(page, 'Next workout');
  await expect(next.locator('.chip', { hasText: /\d+ TSS/ })).toBeVisible();
  await expect(next.locator('.disclaimer')).toBeVisible();

  // Latest analysis of the demo activity, also with its TSS chip + disclaimer.
  const analysis = card(page, 'Latest analysis');
  await expect(analysis.locator('.chip', { hasText: /\d+ TSS/ })).toBeVisible();
  await expect(analysis.locator('.disclaimer')).toBeVisible();

  await expect(page.getByText('API unavailable.')).toHaveCount(0);

  await page.goto('/#progress/metric/form');
  // Fitness trend: the Recharts PMC — CTL area + ATL line on the main panel,
  // TSB on the form panel over the core form bands (three series in all).
  const trend = card(page, 'Fitness trend');
  const chart = trend.getByRole('img', { name: /Performance management chart/ });
  await expect(chart).toBeVisible();
  await expect(chart.locator('path.recharts-area-curve')).toHaveCount(1);
  await expect(chart.locator('path.recharts-line-curve')).toHaveCount(1);
  const form = trend.getByRole('img', { name: /Form \(TSB\)/ });
  await expect(form.locator('path.recharts-line-curve')).toHaveCount(1);
  await expect(form.locator('.recharts-reference-area').first()).toBeVisible();

  // Weekly volume bars and the HR-zone chart with its 80/20 split, each on
  // its metric's page (NAV-011).
  await page.goto('/#progress/metric/weeklyVolume');
  await expect(
    card(page, 'Weekly volume').getByRole('img', { name: /Weekly distance/ }),
  ).toBeVisible();
  await page.goto('/#progress/metric/intensity');
  const zones = card(page, 'Time in zones');
  await expect(zones.getByRole('img', { name: /Time in heart-rate zones/ })).toBeVisible();
  await expect(zones.getByText(/80\/20 target|80% easy target/)).toBeVisible();

  // Recent activities table has demo rows (Progress → Runs, NAV-012).
  await page.goto('/#progress/runs');
  await expect(card(page, 'Recent activities').locator('tbody tr').first()).toBeVisible();

  await expect(page.getByText('API unavailable.')).toHaveCount(0);
});

test('PMC tooltip on hover and keyboard focus, and the range selector (RACE-003)', async ({
  page,
}) => {
  await page.goto('/#progress/metric/form');
  const trend = card(page, 'Fitness trend');
  const chart = trend.getByRole('img', { name: /Performance management chart/ });
  await expect(chart).toBeVisible();
  const tooltip = trend.locator('.chart-tooltip').first();

  // Hover (hover() scrolls the chart into view first): all three values.
  const box = await chart.boundingBox();
  if (!box) throw new Error('chart has no box');
  await chart.hover({ position: { x: box.width * 0.6, y: box.height / 2 } });
  await expect(tooltip).toBeVisible();
  await expect(tooltip).toContainText('Fitness (CTL)');
  await expect(tooltip).toContainText('Fatigue (ATL)');
  await expect(tooltip).toContainText('Form (TSB)');
  await page.mouse.move(0, 0);

  // Keyboard: focus the chart and step through days with the arrow keys.
  await chart.focus();
  await page.keyboard.press('ArrowRight');
  await expect(tooltip).toBeVisible();
  await expect(tooltip).toContainText('Form (TSB)');

  // Range selector: aria-pressed toggle buttons.
  const range = trend.getByRole('group', { name: 'Chart range' });
  await range.getByRole('button', { name: '6 weeks' }).click();
  await expect(range.getByRole('button', { name: '6 weeks' })).toHaveAttribute(
    'aria-pressed',
    'true',
  );
  await expect(chart).toBeVisible();
});

test('generates a demo plan with a week table', async ({ page }) => {
  await page.goto('/#plan');
  const plan = card(page, 'Training plan');
  await plan.getByRole('spinbutton', { name: 'Weeks' }).fill('6');
  await plan.getByRole('button', { name: 'Generate plan' }).click();

  await expect(plan.locator('table tbody tr')).toHaveCount(6);
  await expect(plan.getByText(/Passes all guardrails|Guardrail issues/)).toBeVisible();
  await expect(plan.locator('.disclaimer')).toBeVisible();
});

test('downloads the generated plan as an .ics calendar (RACE-025)', async ({ page }) => {
  await page.goto('/#plan');
  const plan = card(page, 'Training plan');
  await plan.getByRole('spinbutton', { name: 'Weeks' }).fill('6');
  await plan.getByRole('button', { name: 'Generate plan' }).click();

  const download = page.waitForEvent('download');
  await plan.getByRole('link', { name: 'Add to calendar' }).click();
  const file = await download;
  expect(file.suggestedFilename()).toBe('stride-plan.ics');
  const stream = await file.createReadStream();
  let ics = '';
  for await (const chunk of stream) ics += chunk.toString();
  expect(ics.startsWith('BEGIN:VCALENDAR\r\n')).toBe(true);
  expect(ics).toContain('BEGIN:VEVENT\r\n');
});

test('generates a no-race build plan seeded from recent training (MVP-026)', async ({ page }) => {
  await page.goto('/#plan');
  const plan = card(page, 'Training plan');
  await plan.getByRole('button', { name: 'Build fitness' }).click();
  await expect(plan.getByRole('button', { name: 'Build fitness' })).toHaveAttribute(
    'aria-pressed',
    'true',
  );
  await expect(plan.getByRole('combobox', { name: 'Race' })).toHaveCount(0);
  await plan.getByRole('spinbutton', { name: 'Weeks' }).fill('8');
  await plan.getByRole('button', { name: 'Generate build plan' }).click();

  await expect(plan.locator('table tbody tr')).toHaveCount(8);
  await expect(plan.getByText(/Based on your last 4 weeks: [\d.]+ h\/week/)).toBeVisible();
  await expect(plan.getByText('taper', { exact: true })).toHaveCount(0);
  await expect(plan.getByText(/Passes all guardrails/)).toBeVisible();
});

test('rejects an empty weeks field without calling the API', async ({ page }) => {
  // PLAN-043 migration: the saved (demo) season now loads on mount, so "no
  // table" became "no POST /plan, and the saved season's table is unchanged".
  const posts: string[] = [];
  page.on('request', (r) => {
    if (r.method() === 'POST' && /\/plan$/.test(new URL(r.url()).pathname)) posts.push(r.url());
  });
  await page.goto('/#plan');
  const plan = card(page, 'Training plan');
  await expect(plan.locator('table tbody tr')).toHaveCount(12);
  await plan.getByRole('spinbutton', { name: 'Weeks' }).fill('');
  await plan.getByRole('button', { name: 'Generate plan' }).click();
  await expect(plan.getByRole('alert')).toContainText('Enter the number of weeks');
  expect(posts).toEqual([]);
  await expect(plan.locator('table tbody tr')).toHaveCount(12);
});

test('the data-mode toggle exposes aria-pressed', async ({ page }) => {
  await page.goto('/');
  const demo = page.getByRole('button', { name: 'Demo' });
  const live = page.getByRole('button', { name: 'My data' });
  await expect(demo).toHaveAttribute('aria-pressed', 'true');
  await live.click();
  await expect(live).toHaveAttribute('aria-pressed', 'true');
  await expect(demo).toHaveAttribute('aria-pressed', 'false');
  // The e2e API runs on an empty store: live mode shows real empty states.
  await expect(
    card(page, 'Latest analysis').getByText('No activity to analyze yet.'),
  ).toBeVisible();
  // The mode holds across sections.
  await page
    .getByRole('navigation', { name: 'Sections' })
    .getByRole('link', { name: 'Progress' })
    .click();
  await page.getByRole('tab', { name: 'Runs' }).click();
  await expect(card(page, 'Recent activities').getByText('No activities.')).toBeVisible();
  await expect(live).toHaveAttribute('aria-pressed', 'true');
});

test('shows the required Strava attribution', async ({ page }) => {
  await page.goto('/');
  // The compliant "Powered by Strava" badge (GOAL §4) with the exact text and a
  // "View on Strava" affordance are the required attributions in any UI.
  const attribution = page.getByRole('link', { name: 'Powered by Strava' });
  await expect(attribution).toBeVisible();
  await expect(attribution).toHaveText('Powered by Strava');
  // Anchored so it can only match the strava.com host itself, never a lookalike
  // like strava.com.evil.example (js/regex/missing-regexp-anchor).
  await expect(attribution).toHaveAttribute('href', /^https:\/\/(www\.)?strava\.com\/?$/);
});

test('the theme toggle switches, persists and is keyboard operable (RACE-002)', async ({
  page,
}) => {
  await page.emulateMedia({ colorScheme: 'dark' });
  await page.goto('/');
  const html = page.locator('html');
  const theme = page.getByRole('group', { name: 'Theme' });
  // Night track (dark) by default on a dark OS, following the system.
  await expect(theme.getByRole('radio', { name: 'System' })).toBeChecked();
  await expect(html).toHaveAttribute('data-theme', 'dark');

  await theme.getByRole('radio', { name: 'Light' }).check();
  await expect(html).toHaveAttribute('data-theme', 'light');
  await expect(page.locator('meta[name="theme-color"]').first()).toHaveAttribute(
    'content',
    '#F6F8FB',
  );
  await page.reload();
  await expect(html).toHaveAttribute('data-theme', 'light');
  await expect(theme.getByRole('radio', { name: 'Light' })).toBeChecked();

  // Keyboard: arrow keys move the choice within the radio group.
  await theme.getByRole('radio', { name: 'Light' }).focus();
  await page.keyboard.press('ArrowLeft');
  await expect(theme.getByRole('radio', { name: 'Dark' })).toBeChecked();
  await expect(html).toHaveAttribute('data-theme', 'dark');
});

test('uses the self-hosted brand fonts, logo and favicon', async ({ page }) => {
  const external: string[] = [];
  page.on('request', (r) => {
    const url = new URL(r.url());
    if (url.hostname !== 'localhost' && url.hostname !== '127.0.0.1') external.push(r.url());
  });
  await page.goto('/');
  await expect(
    page.getByRole('heading', { level: 1 }).getByRole('img', { name: 'Stride' }),
  ).toBeVisible();
  await expect(card(page, 'Current form').locator('.stat-value').first()).toBeVisible();
  await page.evaluate(() => document.fonts.ready);
  const fonts = await page.evaluate(() => ({
    inter: document.fonts.check('16px Inter'),
    barlow: document.fonts.check('700 48px "Barlow Condensed"'),
    numeric: getComputedStyle(document.querySelector('.stat-value') as Element).fontVariantNumeric,
  }));
  expect(fonts).toEqual({ inter: true, barlow: true, numeric: 'tabular-nums' });
  await expect(page.locator('link[rel="icon"][type="image/svg+xml"]')).toHaveAttribute(
    'href',
    '/favicon.svg',
  );
  expect((await page.request.get('/favicon.svg')).ok()).toBe(true);
  expect(external).toEqual([]);
});
