import AxeBuilder from '@axe-core/playwright';
import { expect, type Page, test } from '@playwright/test';

/**
 * PLAN-043: the "Training plan" card in "lanes and splits". The saved plan
 * loads on mount (`GET /plan`; demo serves the 12-week demo season), drawn as
 * a season strip over the week table, then one week in detail: day lanes with
 * glyphs, steps text and pace ranges, the caps bars and the leaned today
 * marker. Generating a plan replaces it. Axe-clean in both colour schemes.
 */
const card = (page: Page, name: string) =>
  page.locator('section.card').filter({ has: page.getByRole('heading', { level: 2, name }) });

const DEMO_SUMMARY = 'Week 4 of 12, phase II, 7 of 53 km done, two quality sessions.';

async function expectNoSeriousViolations(page: Page) {
  const results = await new AxeBuilder({ page })
    .include('.plan-card')
    .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'best-practice'])
    .analyze();
  const serious = results.violations.filter(
    (v) => v.impact === 'serious' || v.impact === 'critical',
  );
  expect(
    serious.map((v) => ({ id: v.id, impact: v.impact, nodes: v.nodes.map((n) => n.target) })),
  ).toEqual([]);
}

test('the saved demo season loads on mount, on today', async ({ page }) => {
  await page.goto('/#plan');
  const plan = card(page, 'Training plan');
  await expect(plan.locator('table tbody tr')).toHaveCount(12);
  await expect(plan.getByRole('table')).toHaveAccessibleName(DEMO_SUMMARY);
  await expect(plan.getByRole('img', { name: `Season strip. ${DEMO_SUMMARY}` })).toBeVisible();
  await expect(plan.locator('.phase-band')).toHaveCount(4);
  await expect(plan.locator('.today-rule')).toHaveCount(1);
  await expect(plan.locator('.race-rule')).toHaveCount(1);
  const week = plan.getByRole('list', { name: 'Week 4, day by day' });
  await expect(week).toBeVisible();
  const today = week.locator('li[aria-current="date"]');
  await expect(today).toContainText('Thu');
  await expect(today.locator('.today-marker')).toHaveText('Today');
  await expect(plan.locator('.today-marker')).toHaveCount(1);
  // Done sessions keep "View on Strava" (GOAL.md §4).
  await plan.getByRole('button', { name: 'Previous week' }).click();
  await expect(plan.getByRole('list', { name: 'Week 3, day by day' })).toBeVisible();
  await expect(plan.getByRole('link', { name: 'View on Strava' }).first()).toBeVisible();
});

test('generate → week detail → today marker', async ({ page }) => {
  await page.goto('/#plan');
  const plan = card(page, 'Training plan');
  await plan.getByRole('textbox', { name: 'Goal time' }).fill('41:00');
  await plan.getByRole('combobox', { name: 'Run days' }).selectOption('5');
  await plan.getByRole('combobox', { name: 'Long-run day' }).selectOption('7');
  await plan.getByRole('spinbutton', { name: 'Weeks' }).fill('6');
  await plan.getByRole('button', { name: 'Generate plan' }).click();

  await expect(plan.locator('table tbody tr')).toHaveCount(6);
  await expect(plan.getByText(/Passes all guardrails/)).toBeVisible();
  await expect(plan.getByText(/^Goal 41:00:/)).toBeVisible();
  // The generated plan starts today: week 1 is open, today's lane leaned.
  const week = plan.getByRole('list', { name: 'Week 1, day by day' });
  await expect(week).toBeVisible();
  await expect(week.locator(':scope > li')).toHaveCount(7);
  await expect(week.locator('li[aria-current="date"] .today-marker')).toHaveText('Today');
  await expect(week.locator('li[aria-current="date"]')).toContainText('Thu');
  await expect(plan.locator('.split-plate .plate-numeral')).toHaveText(/^\d+(\.\d)?$/);
  await expect(plan.getByText('Intensity vs caps')).toBeVisible();
  await expect(plan.locator('.caps-row')).toHaveCount(6);

  // A later week has quality sessions: glyph, steps text, pace ranges.
  await plan.getByRole('button', { name: 'Next week' }).click();
  await plan.getByRole('button', { name: 'Next week' }).click();
  await plan.getByRole('button', { name: 'Next week' }).click();
  const later = plan.getByRole('list', { name: 'Week 4, day by day' });
  await expect(later.locator('svg.workout-glyph').first()).toBeVisible();
  await expect(later.locator('.lane-steps').first()).toContainText(/ × /);
  await expect(later.getByRole('list', { name: 'Target paces' }).first()).toContainText(
    /\d:\d\d\/km/,
  );
  await expect(plan.locator('.today-marker')).toHaveCount(0);
  await plan.getByRole('button', { name: 'This week' }).click();
  await expect(plan.locator('.today-marker')).toHaveCount(1);
  await expect(plan.getByRole('link', { name: 'Why this pace?' })).toHaveAttribute(
    'href',
    /docs\/science\/daniels\.md#paces$/,
  );
});

test('live mode with no saved plan invites generation', async ({ page }) => {
  await page.goto('/#plan');
  await page.getByRole('button', { name: 'My data' }).click();
  const plan = card(page, 'Training plan');
  await expect(plan.getByText(/No saved plan yet/)).toBeVisible();
  await expect(plan.locator('table')).toHaveCount(0);
});

for (const scheme of ['light', 'dark'] as const) {
  test.describe(`${scheme} colour scheme`, () => {
    test.use({ colorScheme: scheme });

    test('saved season, week detail and caps are axe-clean', async ({ page }) => {
      await page.goto('/#plan');
      await expect(page.locator('html')).toHaveAttribute('data-theme', scheme);
      const plan = card(page, 'Training plan');
      await expect(plan.getByRole('img', { name: /^Season strip\./ })).toBeVisible();
      await expect(plan.locator('.today-marker')).toBeVisible();
      await expectNoSeriousViolations(page);
      await plan.getByRole('button', { name: 'Previous week' }).click();
      await expect(plan.locator('.lane-status.status-completed').first()).toBeVisible();
      await expectNoSeriousViolations(page);
    });

    test('generated plan with a goal time is axe-clean', async ({ page }) => {
      await page.goto('/#plan');
      const plan = card(page, 'Training plan');
      await plan.getByRole('textbox', { name: 'Goal time' }).fill('41:00');
      await plan.getByRole('button', { name: 'Generate plan' }).click();
      await expect(plan.getByText(/Passes all guardrails/)).toBeVisible();
      await expect(plan.locator('.today-marker')).toBeVisible();
      await expectNoSeriousViolations(page);
    });

    test('live empty state and a bad goal time are axe-clean', async ({ page }) => {
      await page.goto('/#plan');
      await page.getByRole('button', { name: 'My data' }).click();
      const plan = card(page, 'Training plan');
      await expect(plan.getByText(/No saved plan yet/)).toBeVisible();
      await plan.getByRole('textbox', { name: 'Goal time' }).fill('soon');
      await plan.getByRole('button', { name: 'Generate plan' }).click();
      await expect(plan.getByRole('alert')).toBeVisible();
      await expectNoSeriousViolations(page);
    });
  });
}
