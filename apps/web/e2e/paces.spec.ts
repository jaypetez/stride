import AxeBuilder from '@axe-core/playwright';
import { expect, type Page, test } from '@playwright/test';

/**
 * PLAN-044: the "Paces" card renders core's pace ladder as a real table (five
 * lanes, E a range, letter beside every colour), decorative lanes on one pace
 * axis, the VDOT provenance plate and "why this pace?" links to the methods
 * page; axe-clean in both colour schemes.
 */
const card = (page: Page, name: string) =>
  page.locator('section.card').filter({ has: page.getByRole('heading', { level: 2, name }) });

for (const scheme of ['light', 'dark'] as const) {
  test.describe(`${scheme} colour scheme`, () => {
    test.use({ colorScheme: scheme });

    test('demo pace ladder: table, lanes, provenance, links, accessible', async ({ page }) => {
      await page.goto('/#plan');
      const paces = card(page, 'Paces');
      const table = paces.getByRole('table', { name: /Daniels training paces at VDOT 48\.4/ });
      await expect(table).toBeVisible();
      const rows = table.locator('tbody tr');
      await expect(rows).toHaveCount(5);
      await expect(rows.nth(0).getByRole('rowheader')).toHaveText('EEasy');
      await expect(rows.nth(0)).toContainText(/\d:\d\d–\d:\d\d/);
      await expect(rows.nth(4).getByRole('rowheader')).toHaveText('RRepetition');
      await expect(paces.locator('tbody .lane-cell[aria-hidden="true"]')).toHaveCount(5);
      await expect(paces.locator('.lane-letter')).toHaveText(['E', 'M', 'T', 'I', 'R']);

      await expect(paces.locator('.paces-plate')).toContainText('VDOT 48.4');
      await expect(paces.locator('.paces-plate')).toContainText('from 5k race');
      await expect(paces.getByRole('link', { name: 'Why this pace?' })).toHaveAttribute(
        'href',
        /docs\/science\/daniels\.md#paces$/,
      );
      await expect(
        paces.getByRole('link', { name: 'Where does my VDOT come from?' }),
      ).toHaveAttribute('href', /docs\/science\/daniels\.md#vdot$/);

      const results = await new AxeBuilder({ page })
        .include('.paces')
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

test('live mode with no data shows the reason and the time-trial hint', async ({ page }) => {
  await page.goto('/#plan');
  await page.getByRole('button', { name: 'My data' }).click();
  const paces = card(page, 'Paces');
  await expect(paces.getByText(/No current VDOT yet/)).toBeVisible();
  await expect(paces.getByText(/stride time-trial add/)).toBeVisible();
  await expect(paces.getByRole('table')).toHaveCount(0);
});
