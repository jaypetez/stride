import AxeBuilder from '@axe-core/playwright';
import { expect, type Page, test } from '@playwright/test';

/**
 * RACE-012: the Races card renders the races RACE-011 detects in the demo
 * history (a parkrun 5k and a half marathon) as a timeline with distance
 * badges, finish time, VDOT, medal art and the "why we think this was a race"
 * reasons. Demo mode is read-only, so confirm/reject are disabled and explained.
 */
const card = (page: Page, name: string) =>
  page.locator('section.card').filter({ has: page.getByRole('heading', { level: 2, name }) });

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

test('demo races timeline shows the planted races with medal art and reasons', async ({ page }) => {
  await page.goto('/#progress/records');
  const races = card(page, 'Races');
  const timeline = races.getByRole('list', { name: 'Race timeline' });
  const items = timeline.locator(':scope > li');
  await expect(items).toHaveCount(2);

  const half = items.nth(0);
  await expect(half.getByRole('heading', { name: 'City Half Marathon' })).toBeVisible();
  await expect(half.locator('.race-distance')).toHaveText('half marathon');
  await expect(half).toContainText('1:36:00');
  await expect(half).toContainText('VDOT 47.3');
  await expect(half.locator('img.race-medal')).toBeVisible();

  const parkrun = items.nth(1);
  await expect(parkrun.getByRole('heading', { name: 'Saturday parkrun' })).toBeVisible();
  await expect(parkrun.locator('.race-distance')).toHaveText('5k');
  await expect(parkrun).toContainText('20:30');

  // The reasons are behind an accessible disclosure.
  const why = parkrun.locator('details.race-why');
  await expect(why.getByText('Name suggests a race (parkrun)')).toBeHidden();
  await why.locator('summary').click();
  await expect(why.getByText('Name suggests a race (parkrun)')).toBeVisible();

  // Demo is read-only: the verdict buttons are disabled and explained.
  await expect(races.getByText(/Demo data is read-only/)).toBeVisible();
  await expect(
    races.getByRole('button', { name: 'Confirm race: Saturday parkrun' }),
  ).toBeDisabled();
  await expect(races.getByRole('button', { name: 'Not a race: Saturday parkrun' })).toBeDisabled();

  // Near-miss candidates are collapsed under "Possible races".
  await races.getByText(/^Possible races \(\d+\)$/).click();
  await expect(races.getByRole('list', { name: 'Possible races' })).toBeVisible();
});

for (const scheme of ['light', 'dark'] as const) {
  test.describe(`${scheme} colour scheme`, () => {
    test.use({ colorScheme: scheme });

    test('races card (disclosures open) has no serious axe violations', async ({ page }) => {
      await page.goto('/#progress/records');
      const races = card(page, 'Races');
      await expect(races.getByRole('list', { name: 'Race timeline' })).toBeVisible();
      await races.locator('details.race-why summary').first().click();
      await races.getByText(/^Possible races \(\d+\)$/).click();
      await expect(races.getByRole('list', { name: 'Possible races' })).toBeVisible();
      await expectNoSeriousViolations(page);
    });
  });
}
