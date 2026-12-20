import AxeBuilder from '@axe-core/playwright';
import { expect, type Page, test } from '@playwright/test';

/**
 * PLAN-045: the VDOT progression card renders core's step history (evidence
 * dots), the 80% band to race day, the dashed goal line and the predicted time
 * as the hero numeral, with screen-reader tables; axe-clean in both schemes.
 */
const card = (page: Page, name: string) =>
  page.locator('section.card').filter({ has: page.getByRole('heading', { level: 2, name }) });

for (const scheme of ['light', 'dark'] as const) {
  test.describe(`${scheme} colour scheme`, () => {
    test.use({ colorScheme: scheme });

    test('demo VDOT progression: steps, band, goal line, accessible', async ({ page }) => {
      await page.goto('/#progress/metric/vdot');
      const vdot = card(page, 'VDOT progression');
      const chart = vdot.getByRole('img', { name: /VDOT progression chart/ });
      await expect(chart).toBeVisible();
      await expect(chart).toHaveAccessibleName(/now 48\.4/);
      await expect(vdot.locator('.stat-value').first()).toHaveText('43:09');
      await expect(vdot.locator('circle.evidence')).toHaveCount(2);
      await expect(vdot.locator('.band-area .recharts-area-area')).toHaveCount(1);
      await expect(vdot.locator('.goal-line')).toHaveCount(1);
      const steps = vdot.getByRole('table', { name: /VDOT steps and the evidence/ });
      await expect(steps.locator('tbody tr')).toHaveCount(3);
      await expect(steps.locator('tbody tr').nth(1)).toContainText('Race 5.0 km in 20:30');

      const results = await new AxeBuilder({ page })
        .include('.vdot-progression')
        .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'best-practice'])
        .analyze();
      const serious = results.violations.filter(
        (v) => v.impact === 'serious' || v.impact === 'critical',
      );
      expect(
        serious.map((v) => ({ id: v.id, impact: v.impact, nodes: v.nodes.map((n) => n.target) })),
      ).toEqual([]);
    });
  });
}

test('live mode with no data shows the reason instead of a chart', async ({ page }) => {
  await page.goto('/#progress/metric/vdot');
  await page.getByRole('button', { name: 'My data' }).click();
  const vdot = card(page, 'VDOT progression');
  await expect(vdot.getByText(/start the VDOT history/)).toBeVisible();
  await expect(vdot.getByRole('img')).toHaveCount(0);
});
