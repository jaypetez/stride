import AxeBuilder from '@axe-core/playwright';
import { expect, type Page, test } from '@playwright/test';

/**
 * axe-core scans of every dashboard view (AUD-019 / AUD-021): no serious or
 * critical violations allowed.
 *
 * The "Powered by Strava" badge is excluded: its orange-on-orange styling is the
 * Strava brand treatment and changing it was explicitly declined (#438). Every
 * other element, including the "View on Strava" links, is scanned.
 */
const card = (page: Page, name: string) =>
  page.locator('section.card').filter({ has: page.getByRole('heading', { level: 2, name }) });

/** Open a section from the nav, as a user would. */
const openSection = (page: Page, name: 'Today' | 'Plan' | 'Progress' | 'You') =>
  page.getByRole('navigation', { name: 'Sections' }).getByRole('link', { name }).click();

async function expectNoSeriousViolations(page: Page) {
  const results = await new AxeBuilder({ page })
    .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'best-practice'])
    .exclude('.powered-by-strava')
    .analyze();
  const serious = results.violations.filter(
    (v) => v.impact === 'serious' || v.impact === 'critical',
  );
  expect(
    serious.map((v) => ({ id: v.id, impact: v.impact, nodes: v.nodes.map((n) => n.target) })),
  ).toEqual([]);
}

for (const scheme of ['light', 'dark'] as const) {
  test.describe(`${scheme} colour scheme`, () => {
    test.use({ colorScheme: scheme });

    test('demo Today', async ({ page }) => {
      await page.goto('/');
      // The OS scheme drives the default "system" theme.
      await expect(page.locator('html')).toHaveAttribute('data-theme', scheme);
      await expect(card(page, 'Next workout').locator('.disclaimer')).toBeVisible();
      await expect(card(page, 'Latest analysis').locator('.disclaimer')).toBeVisible();
      await expectNoSeriousViolations(page);
    });

    test('demo Plan', async ({ page }) => {
      await page.goto('/#plan');
      await expect(card(page, 'Training plan').locator('table tbody tr').first()).toBeVisible();
      await expect(card(page, 'Paces').locator('tbody tr').first()).toBeVisible();
      await expectNoSeriousViolations(page);
    });

    test('demo Progress', async ({ page }) => {
      await page.goto('/#progress');
      await expect(page.getByTestId('progress.tile.form')).toBeVisible();
      await expectNoSeriousViolations(page);
    });

    test('demo Progress Runs and a run page (NAV-012)', async ({ page }) => {
      await page.goto('/#progress/runs');
      await expect(card(page, 'Recent activities').locator('tbody tr').first()).toBeVisible();
      await expectNoSeriousViolations(page);
      await card(page, 'Recent activities').locator('tbody tr td.name a').first().click();
      await expect(page).toHaveURL(/#progress\/runs\/[^/]+$/);
      await expect(page.getByRole('link', { name: '‹ Back to Runs' })).toBeVisible();
      await expect(page.locator('.run-stats')).toBeVisible();
      await expectNoSeriousViolations(page);
    });

    test('demo Progress Records (NAV-012)', async ({ page }) => {
      await page.goto('/#progress/records');
      await expect(card(page, 'Shoes').getByRole('progressbar').first()).toBeVisible();
      await expect(card(page, 'Personal records')).toBeVisible();
      await expectNoSeriousViolations(page);
    });

    test('demo metric page (NAV-011)', async ({ page }) => {
      await page.goto('/#progress/metric/form');
      await expect(page.getByRole('img', { name: /Performance management chart/ })).toBeVisible();
      await expect(page.getByRole('heading', { level: 2, name: 'Related' })).toBeVisible();
      await expectNoSeriousViolations(page);
    });

    test('You', async ({ page }) => {
      await page.goto('/#you');
      await expect(card(page, 'Settings')).toBeVisible();
      await expectNoSeriousViolations(page);
    });

    test('bottom bar on a narrow screen', async ({ page }) => {
      await page.setViewportSize({ width: 390, height: 844 });
      await page.goto('/');
      const nav = page.getByRole('navigation', { name: 'Sections' });
      await expect(nav).toBeVisible();
      await expect(card(page, 'Next workout').locator('.disclaimer')).toBeVisible();
      await expectNoSeriousViolations(page);
    });

    test('explicit theme choice from the header toggle', async ({ page }) => {
      await page.goto('/');
      // Pick the theme explicitly (not via the OS) and re-scan in it.
      const label = scheme === 'light' ? 'Light' : 'Dark';
      await page.getByRole('group', { name: 'Theme' }).getByRole('radio', { name: label }).check();
      await expect(page.locator('html')).toHaveAttribute('data-theme', scheme);
      await expect(card(page, 'Current form').locator('.stat-value').first()).toBeVisible();
      await expectNoSeriousViolations(page);
    });

    test('generated plan with guardrail status', async ({ page }) => {
      await page.goto('/#plan');
      const plan = card(page, 'Training plan');
      await plan.getByRole('button', { name: 'Generate plan' }).click();
      await expect(plan.locator('table tbody tr').first()).toBeVisible();
      await expectNoSeriousViolations(page);
    });

    test('generated build plan (Race | Build fitness toggle)', async ({ page }) => {
      await page.goto('/#plan');
      const plan = card(page, 'Training plan');
      await plan.getByRole('button', { name: 'Build fitness' }).click();
      await plan.getByRole('button', { name: 'Generate build plan' }).click();
      await expect(plan.locator('.seed-summary')).toBeVisible();
      await expect(plan.locator('table tbody tr').first()).toBeVisible();
      await expectNoSeriousViolations(page);
    });

    test('safety flags (STOP and WARN)', async ({ page }) => {
      await page.goto('/');
      await page.getByRole('textbox', { name: /How do you feel today/ }).fill('chest pain');
      await page.getByRole('button', { name: 'Check in' }).click();
      await expect(card(page, 'Next workout').getByRole('alert')).toBeVisible();
      await expectNoSeriousViolations(page);
      await openSection(page, 'Plan');
      const plan = card(page, 'Training plan');
      await plan.getByRole('button', { name: 'Generate plan' }).click();
      await expect(plan.getByRole('alert')).toBeVisible();
      await expectNoSeriousViolations(page);

      await openSection(page, 'Today');
      await page.getByRole('textbox', { name: /How do you feel today/ }).fill('a bit sore');
      await page.getByRole('button', { name: 'Check in' }).click();
      await expect(card(page, 'Next workout').locator('.flag-warn')).toBeVisible();
      await expectNoSeriousViolations(page);
    });

    test('readiness after an elevated resting-HR check-in (RACE-023)', async ({ page }) => {
      await page.goto('/');
      await page.getByRole('spinbutton', { name: /Resting HR/ }).fill('66');
      await page.getByRole('button', { name: 'Check in' }).click();
      await expect(card(page, 'Readiness').locator('circle.rhr-dot.elevated')).toHaveCount(1);
      await expectNoSeriousViolations(page);

      await page.getByRole('spinbutton', { name: /Resting HR/ }).fill('300');
      await page.getByRole('button', { name: 'Check in' }).click();
      await expect(page.locator('#rhr-error')).toBeVisible();
      await expectNoSeriousViolations(page);
    });

    test('race predictions card with the goal gauge (RACE-014)', async ({ page }) => {
      await page.goto('/#progress/metric/racePrediction');
      const predictions = card(page, 'Race predictions');
      await expect(predictions.getByRole('img', { name: 'Goal feasibility gauge' })).toBeVisible();
      await expect(predictions.locator('tbody tr')).toHaveCount(4);
      await expectNoSeriousViolations(page);
    });

    test('race-day pacing card with the wristband open (RACE-015)', async ({ page }) => {
      await page.goto('/#plan');
      const pacing = card(page, 'Race-day pacing');
      await expect(pacing.locator('tbody tr')).toHaveCount(10);
      await pacing.getByRole('button', { name: 'Wristband' }).click();
      await expect(pacing.getByRole('list', { name: /Wristband/ })).toBeVisible();
      await expectNoSeriousViolations(page);
    });

    test('training calendar heatmap with a day tooltip (RACE-020)', async ({ page }) => {
      await page.goto('/#progress/metric/streak');
      const cal = card(page, 'Training calendar');
      await cal.locator('td[tabindex="0"]').focus();
      await page.keyboard.press('ArrowUp');
      await expect(page.locator('.calendar-tooltip')).toBeVisible();
      await expectNoSeriousViolations(page);
    });

    test('live mode (empty store) and form error', async ({ page }) => {
      await page.goto('/');
      await page.getByRole('button', { name: 'My data' }).click();
      await openSection(page, 'Progress');
      await page.getByRole('tab', { name: 'Runs' }).click();
      await expect(card(page, 'Recent activities').getByText('No activities.')).toBeVisible();
      await expectNoSeriousViolations(page);
      await openSection(page, 'Plan');
      const plan = card(page, 'Training plan');
      await plan.getByRole('spinbutton', { name: 'Weeks' }).fill('');
      await plan.getByRole('button', { name: 'Generate plan' }).click();
      await expect(plan.getByRole('alert')).toBeVisible();
      await expectNoSeriousViolations(page);
    });
  });
}
