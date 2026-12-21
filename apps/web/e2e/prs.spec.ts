import { expect, type Page, test } from '@playwright/test';

/**
 * RACE-013: the Personal records card lists the best effort per standard
 * distance with medal art. Demo PRs come from the demo races (5k parkrun,
 * half marathon) and the streamed demo run (400 m, 1 km, 1 mile).
 */
const card = (page: Page, name: string) =>
  page.locator('section.card').filter({ has: page.getByRole('heading', { level: 2, name }) });

test('demo personal records card shows race PRs with medals', async ({ page }) => {
  await page.goto('/#progress/records');
  const prs = card(page, 'Personal records');
  await expect(prs.locator('li.pr')).toHaveCount(5);
  await expect(prs.getByText('20:35')).toBeVisible();
  await expect(prs.getByText('1:36:05')).toBeVisible();
  await expect(prs.locator('img.pr-medal').first()).toBeVisible();
  await expect(prs.getByText(/No effort yet: 10k, marathon/)).toBeVisible();
});
