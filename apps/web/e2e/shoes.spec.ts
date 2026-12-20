import { expect, type Page, test } from '@playwright/test';

/**
 * RACE-021: the Shoes card lists each shoe's mileage against its retirement
 * distance with an accessible progress bar, warns when a shoe nears its limit,
 * and links back to Strava. Demo mode has two shoes, one near retirement.
 */
const card = (page: Page, name: string) =>
  page.locator('section.card').filter({ has: page.getByRole('heading', { level: 2, name }) });

test('demo shoes card shows two shoes, one near retirement', async ({ page }) => {
  await page.goto('/#progress/records');
  const shoes = card(page, 'Shoes');
  const bars = shoes.getByRole('progressbar');
  await expect(bars).toHaveCount(2);
  await expect(shoes.getByRole('progressbar', { name: 'Daily trainer' })).toHaveAttribute(
    'aria-valuetext',
    /652\.4 of 700 km \(93%\)/,
  );
  await expect(shoes.getByText('Retire soon')).toBeVisible();
  await expect(shoes.getByRole('status')).toContainText('close to its retirement distance');
  await expect(shoes.getByRole('link', { name: 'View on Strava' }).first()).toHaveAttribute(
    'href',
    'https://www.strava.com/shoes/10001',
  );
  await expect(shoes.locator('img.shoe-art').first()).toBeVisible();
});
