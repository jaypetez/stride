import { expect, type Page, test } from '@playwright/test';

/**
 * RACE-020: the Training calendar card shows core's streaks and a GitHub-style
 * heatmap of daily load (demo history, pinned STRIDE_NOW 2026-07-09) that is
 * keyboard navigable with a tooltip per day.
 */
const card = (page: Page, name: string) =>
  page.locator('section.card').filter({ has: page.getByRole('heading', { level: 2, name }) });

test('demo calendar: streak tiles, 53-week heatmap, keyboard tooltip', async ({ page }) => {
  await page.goto('/#progress/metric/streak');
  const cal = card(page, 'Training calendar');
  const grid = cal.getByRole('table', { name: 'Training calendar, 53 weeks' });
  await expect(grid).toBeVisible();
  await expect(grid.getByRole('row')).toHaveCount(7);
  await expect(cal.locator('.stat-tile').filter({ hasText: 'Week streak' })).toContainText('7');
  await expect(cal.locator('td[data-level="4"]').first()).toBeVisible();
  await expect(cal.locator('p.sr-only').first()).toContainText('32 active days');

  // One tab stop, on "today"; arrows move it and the tooltip follows.
  const today = grid.locator('td[tabindex="0"]');
  await expect(today).toHaveAttribute('data-date', '2026-07-09');
  await today.focus();
  await expect(page.locator('.calendar-tooltip')).toContainText('Thu, Jul 9, 2026: rest day');
  await page.keyboard.press('ArrowUp');
  await expect(page.locator(':focus')).toHaveAttribute('data-date', '2026-07-08');
  await expect(page.locator('.calendar-tooltip')).toContainText(/Wed, Jul 8, 2026: .* km/);
  await page.keyboard.press('Escape');
  await expect(page.locator('.calendar-tooltip')).toHaveCount(0);
});

test('live mode with no data: an all-rest grid and zero streaks', async ({ page }) => {
  await page.goto('/#progress/metric/streak');
  await page.getByRole('button', { name: 'My data' }).click();
  const cal = card(page, 'Training calendar');
  await expect(cal.locator('.stat-tile').filter({ hasText: 'Day streak' })).toContainText('0');
  await expect(cal.getByRole('table')).toBeVisible();
  await expect(cal.locator('td[data-level]:not([data-level="0"])')).toHaveCount(0);
});
