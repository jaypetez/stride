import { expect, type Page, test } from '@playwright/test';

/**
 * RACE-022: the check-in takes today's temperature and dew point (°C); the next
 * workout's target pace is heat-adjusted in core and shown with the % applied.
 * Conditions ride along as a query and are never saved.
 */
const card = (page: Page, name: string) =>
  page.locator('section.card').filter({ has: page.getByRole('heading', { level: 2, name }) });

test('warm conditions show a heat-adjusted pace with the % applied', async ({ page }) => {
  await page.goto('/');
  await page.getByRole('spinbutton', { name: /Temp/ }).fill('30');
  await page.getByRole('spinbutton', { name: /Dew point/ }).fill('20');
  await page.getByRole('button', { name: 'Check in' }).click();

  const next = card(page, 'Next workout');
  await expect(next.locator('.chip', { hasText: '+5.1% heat' })).toBeVisible();
  await expect(next.locator('.heat-note')).toContainText('paces slowed 5.1%');
});

test('extreme heat raises the heat warning and drops the pace target', async ({ page }) => {
  await page.goto('/');
  await page.getByRole('spinbutton', { name: /Temp/ }).fill('40');
  await page.getByRole('spinbutton', { name: /Dew point/ }).fill('30');
  await page.getByRole('button', { name: 'Check in' }).click();

  const next = card(page, 'Next workout');
  await expect(next.getByText(/Heat warning/)).toBeVisible();
  await expect(next.locator('.heat-note')).toContainText('hard running not recommended');
  await expect(next.locator('.chip', { hasText: '/km' })).toHaveCount(0);
});

test('a dew point above the temperature is rejected in the form', async ({ page }) => {
  await page.goto('/');
  await page.getByRole('spinbutton', { name: /Temp/ }).fill('20');
  await page.getByRole('spinbutton', { name: /Dew point/ }).fill('25');
  await page.getByRole('button', { name: 'Check in' }).click();
  await expect(page.locator('#heat-error')).toContainText('Dew point cannot be higher');
});
