import { expect, type Page, test } from '@playwright/test';

/**
 * NAV-010: four sections behind hash routes. Back and Forward move between
 * them, a reload keeps the section, old links redirect, and the Strava
 * attribution stays on every view.
 */
const nav = (page: Page) => page.getByRole('navigation', { name: 'Sections' });
const cardTitles = (page: Page) => page.locator('section.card > h2');

test('Back and Forward move between sections; a reload keeps the section', async ({ page }) => {
  await page.goto('/');
  await expect(nav(page).getByRole('link', { name: 'Today' })).toHaveAttribute(
    'aria-current',
    'page',
  );
  await expect(page.getByRole('heading', { level: 2, name: 'Next workout' })).toBeVisible();

  await nav(page).getByRole('link', { name: 'Plan' }).click();
  await expect(page).toHaveURL(/#plan$/);
  await expect(page.getByRole('heading', { level: 2, name: 'Training plan' })).toBeVisible();
  await expect(page.getByRole('heading', { level: 2, name: 'Next workout' })).toHaveCount(0);

  await nav(page).getByRole('link', { name: 'Progress' }).click();
  await expect(page).toHaveURL(/#progress$/);
  await expect(page.getByRole('heading', { level: 2, name: 'Form and load' })).toBeVisible();
  await expect(page).toHaveTitle('Progress · Stride');

  await page.goBack();
  await expect(page).toHaveURL(/#plan$/);
  await expect(page.getByRole('heading', { level: 2, name: 'Training plan' })).toBeVisible();
  await expect(nav(page).getByRole('link', { name: 'Plan' })).toHaveAttribute(
    'aria-current',
    'page',
  );

  await page.goBack();
  await expect(page.getByRole('heading', { level: 2, name: 'Next workout' })).toBeVisible();

  await page.goForward();
  await expect(page).toHaveURL(/#plan$/);
  await page.reload();
  await expect(page.getByRole('heading', { level: 2, name: 'Training plan' })).toBeVisible();
  await expect(nav(page).getByRole('link', { name: 'Plan' })).toHaveAttribute(
    'aria-current',
    'page',
  );
});

test('only the visible section fetches its data', async ({ page }) => {
  const calls: string[] = [];
  page.on('request', (r) => {
    const url = new URL(r.url());
    if (url.pathname.startsWith('/api/')) calls.push(url.pathname.replace(/^\/api/, ''));
  });
  await page.goto('/#you');
  await expect(page.getByRole('heading', { level: 2, name: 'Settings' })).toBeVisible();
  await page.waitForLoadState('networkidle');
  expect(calls).toEqual([]);

  await nav(page).getByRole('link', { name: 'Plan' }).click();
  await expect(page.getByRole('heading', { level: 2, name: 'Training plan' })).toBeVisible();
  await page.waitForLoadState('networkidle');
  for (const path of ['/next', '/wellness', '/activities', '/shoes', '/races', '/calendar']) {
    expect(calls).not.toContain(path);
  }
});

test('old links redirect without a Back bounce, unknown ones open Today', async ({ page }) => {
  await page.goto('/#shoes');
  await expect(page).toHaveURL(/#progress\/records$/);
  await expect(page.getByRole('heading', { level: 2, name: 'Shoes' })).toBeVisible();

  await page.goto('/#paces');
  await expect(page).toHaveURL(/#plan$/);
  await expect(page.getByRole('heading', { level: 2, name: 'Paces' })).toBeVisible();

  await page.goto('/#no-such-place');
  await expect(page).toHaveURL(/#today$/);
  await expect(page.getByRole('heading', { level: 2, name: 'Next workout' })).toBeVisible();
});

for (const hash of ['today', 'plan', 'progress', 'you']) {
  test(`#${hash} keeps the Strava attribution`, async ({ page }) => {
    await page.goto(`/#${hash}`);
    // Progress opens on its Overview (the metric hub, NAV-012), which has no cards.
    const firstTitle =
      hash === 'progress'
        ? page.locator('.progress-hub .metric-group-title').first()
        : cardTitles(page).first();
    await expect(firstTitle).toBeVisible();
    await expect(
      page.getByRole('contentinfo').getByRole('link', { name: 'Powered by Strava' }),
    ).toBeVisible();
  });
}

test('a narrow screen gets a bottom bar that switches sections', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto('/');
  const bar = nav(page);
  const box = await bar.boundingBox();
  if (!box) throw new Error('nav has no box');
  // Pinned to the bottom of the viewport.
  expect(Math.round(box.y + box.height)).toBe(844);
  await bar.getByRole('link', { name: 'Progress' }).click();
  await expect(page.getByRole('tab', { name: 'Overview', selected: true })).toBeVisible();
});
