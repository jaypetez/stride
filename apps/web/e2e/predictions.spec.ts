import { expect, type Page, test } from '@playwright/test';

/**
 * RACE-014: the Race predictions card shows core's estimates (Daniels VDOT and
 * Riegel) per distance and rates the demo goal on an accessible gauge; live
 * mode with an empty store shows core's reason instead of numbers.
 */
const card = (page: Page, name: string) =>
  page.locator('section.card').filter({ has: page.getByRole('heading', { level: 2, name }) });

test('demo race predictions: estimates per distance and a rated goal', async ({ page }) => {
  await page.goto('/#progress/metric/racePrediction');
  const predictions = card(page, 'Race predictions');
  await expect(predictions.locator('tbody tr')).toHaveCount(4);
  await expect(predictions.locator('tbody tr').nth(1)).toContainText('43:20');
  await expect(predictions.getByText(/City Half Marathon/)).toBeVisible();
  const gauge = predictions.getByRole('img', { name: 'Goal feasibility gauge' });
  await expect(gauge).toBeVisible();
  await expect(gauge).toHaveAccessibleDescription(/rated stretch/);
  await expect(predictions.locator('.stat-sub').first()).toHaveText('stretch');
});

test('live mode with no data shows the reason instead of numbers', async ({ page }) => {
  await page.goto('/#progress/metric/racePrediction');
  await page.getByRole('button', { name: 'My data' }).click();
  const predictions = card(page, 'Race predictions');
  await expect(predictions.getByText(/Not enough data to predict race times/)).toBeVisible();
  await expect(predictions.locator('table')).toHaveCount(0);
});
