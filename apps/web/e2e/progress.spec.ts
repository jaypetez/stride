import AxeBuilder from '@axe-core/playwright';
import { expect, type Page, test } from '@playwright/test';

/**
 * NAV-011: the Progress hub shows every metric tile in its fixed group; a
 * tile opens its metric page (headline, range switch, chart, what it means,
 * how Stride works it out, related tiles); Back returns to the hub. Every
 * number comes from core through `GET /metrics` and `GET /metrics/:id`.
 */
const hub = (page: Page) => page.getByRole('region', { name: 'Progress overview' });

async function expectNoSeriousViolations(page: Page) {
  const { violations } = await new AxeBuilder({ page })
    .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'best-practice'])
    .exclude('.powered-by-strava')
    .analyze();
  const serious = violations.filter((v) => v.impact === 'serious' || v.impact === 'critical');
  expect(serious.map((v) => `${v.id}: ${v.help}`)).toEqual([]);
}

test('the hub shows every group and all 13 tiles, each one link', async ({ page }) => {
  await page.goto('/#progress');
  for (const name of ['Form and load', 'Body', 'Performance', 'History']) {
    await expect(hub(page).getByRole('heading', { level: 2, name })).toBeVisible();
  }
  await expect(hub(page).getByRole('link')).toHaveCount(13);
  const form = page.getByTestId('progress.tile.form');
  await expect(form).toHaveAccessibleName(/^Form, /);
  await expect(form).toHaveAttribute('href', '#progress/metric/form');
  await expectNoSeriousViolations(page);
});

test('a tile opens its metric page; the range refetches; Back returns to the hub', async ({
  page,
}) => {
  await page.goto('/#progress');
  await page.getByTestId('progress.tile.vdot').click();
  await expect(page).toHaveURL(/#progress\/metric\/vdot$/);
  await expect(page.getByRole('heading', { level: 2, name: 'VDOT', exact: true })).toBeVisible();
  for (const name of ['What it means', 'How Stride works it out', 'Related']) {
    await expect(page.getByRole('heading', { level: 2, name })).toBeVisible();
  }
  await expect(page.getByRole('img', { name: /VDOT chart/ })).toBeVisible();
  await expect(page.getByRole('link', { name: 'Read the method' })).toHaveAttribute(
    'href',
    /docs\/science\/daniels\.md#vdot$/,
  );

  const range = page.getByRole('group', { name: 'Range' });
  await expect(range.getByRole('radio', { name: '3 months' })).toBeChecked();
  const refetch = page.waitForResponse((r) => /\/metrics\/vdot\?.*range=1y/.test(r.url()));
  await range.getByRole('radio', { name: '1 year' }).check();
  await refetch;
  await expect(range.getByRole('radio', { name: '1 year' })).toBeChecked();

  // Arrow keys move the choice (native radios).
  await range.getByRole('radio', { name: '1 year' }).focus();
  await page.keyboard.press('ArrowRight');
  await expect(range.getByRole('radio', { name: 'All time' })).toBeChecked();

  await page.goBack();
  await expect(page).toHaveURL(/#progress$/);
  await expect(hub(page)).toBeVisible();
});

test('a related tile moves to that metric, and the page is axe-clean', async ({ page }) => {
  await page.goto('/#progress/metric/form');
  await expect(page.getByRole('img', { name: /Performance management chart/ })).toBeVisible();
  await page.getByTestId('progress.tile.fatigue').click();
  await expect(page).toHaveURL(/#progress\/metric\/fatigue$/);
  await expect(page.getByRole('heading', { level: 2, name: 'Fatigue', exact: true })).toBeVisible();
  await expectNoSeriousViolations(page);
});

test('an old progress-<id> link redirects to the metric page', async ({ page }) => {
  await page.goto('/#progress-vdot');
  await expect(page).toHaveURL(/#progress\/metric\/vdot$/);
  await expect(page.getByRole('heading', { level: 2, name: 'VDOT', exact: true })).toBeVisible();
});

test('an unknown metric says so', async ({ page }) => {
  await page.goto('/#progress/metric/nope');
  await expect(page.getByText('There is no metric called “nope”.')).toBeVisible();
});

test.describe('Overview, Runs and Records (NAV-012)', () => {
  const tabs = (page: Page) => page.getByRole('tablist', { name: 'Progress views' });

  test('the switch is a tab list: arrow keys select, the view is in the hash, Back returns', async ({
    page,
  }) => {
    await page.goto('/#progress');
    const overview = tabs(page).getByRole('tab', { name: 'Overview' });
    await expect(overview).toHaveAttribute('aria-selected', 'true');
    await overview.focus();
    await page.keyboard.press('ArrowRight');
    await expect(page).toHaveURL(/#progress\/runs$/);
    await expect(tabs(page).getByRole('tab', { name: 'Runs' })).toBeFocused();
    await expect(page.getByRole('tabpanel', { name: 'Runs' })).toBeVisible();
    await page.keyboard.press('ArrowRight');
    await expect(page).toHaveURL(/#progress\/records$/);
    await expect(page.getByRole('heading', { level: 2, name: 'Personal records' })).toBeVisible();
    await page.reload();
    await expect(tabs(page).getByRole('tab', { name: 'Records' })).toHaveAttribute(
      'aria-selected',
      'true',
    );
    await page.goBack();
    await expect(page).toHaveURL(/#progress\/runs$/);
    await expectNoSeriousViolations(page);
  });

  test('a run opens its page with the route; an old #runs-<id> link works', async ({ page }) => {
    await page.goto('/#progress/runs');
    const first = page.locator('td.name a').first();
    const href = await first.getAttribute('href');
    await first.click();
    await expect(page).toHaveURL(new RegExp(`${href}$`));
    await expect(page.locator('.run-stats')).toBeVisible();
    await page.getByRole('link', { name: '‹ Back to Runs' }).click();
    await expect(page).toHaveURL(/#progress\/runs$/);

    await page.goto('/#runs-demo-activity');
    await expect(page).toHaveURL(/#progress\/runs\/demo-activity$/);
    await expect(page.locator('.run-stats')).toBeVisible();
  });
});
