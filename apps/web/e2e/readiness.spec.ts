import { expect, type Page, test } from '@playwright/test';

/**
 * RACE-023: the morning check-in takes a resting HR; readiness (computed in
 * core) and the RHR sparkline render in their own card, and a low readiness
 * downgrades the next workout. Demo mode is read-only: the reading rides along
 * as a query and is never saved.
 */
const card = (page: Page, name: string) =>
  page.locator('section.card').filter({ has: page.getByRole('heading', { level: 2, name }) });

test('demo readiness card shows a score, reasons and the RHR trend', async ({ page }) => {
  await page.goto('/');
  const readiness = card(page, 'Readiness');
  await expect(readiness.getByRole('img', { name: /Resting heart rate trend/ })).toBeVisible();
  await expect(readiness.locator('.stat-value').first()).toHaveText(/^\d+$/);
  await expect(readiness.locator('.reasons li').first()).toContainText('Resting HR');
});

test('an elevated resting HR makes readiness low and the next workout easy', async ({ page }) => {
  await page.goto('/');
  await page.getByRole('spinbutton', { name: /Resting HR/ }).fill('66');
  await page.getByRole('button', { name: 'Check in' }).click();

  const readiness = card(page, 'Readiness');
  await expect(readiness.locator('.stat-sub').first()).toHaveText(/low/i);
  await expect(readiness.locator('.reasons li').first()).toContainText(
    'above your 30-day baseline',
  );
  await expect(readiness.locator('circle.rhr-dot.elevated')).toHaveCount(1);

  const next = card(page, 'Next workout');
  await expect(next.locator('.workout-title')).toHaveText(/Easy run|Recovery run/);
  await expect(next.locator('.why')).toContainText(/readiness is low/i);
});

test('an out-of-range resting HR is rejected in the form', async ({ page }) => {
  await page.goto('/');
  await page.getByRole('spinbutton', { name: /Resting HR/ }).fill('300');
  await page.getByRole('button', { name: 'Check in' }).click();
  await expect(page.locator('#rhr-error')).toContainText('between 25 and 150');
});
