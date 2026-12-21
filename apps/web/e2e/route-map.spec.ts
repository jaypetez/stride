import AxeBuilder from '@axe-core/playwright';
import { expect, type Page, test } from '@playwright/test';

/**
 * RACE-006: the latest run's route map. No network: OpenFreeMap requests are
 * intercepted with `page.route` (a minimal local style, no tiles), and every
 * other external host fails to resolve (playwright.config.ts).
 */
const card = (page: Page) =>
  page
    .locator('section.card')
    .filter({ has: page.getByRole('heading', { level: 2, name: 'Latest analysis' }) });

/** A tile-free style: just a background, so the map renders fully offline. */
function style(bg: string) {
  return {
    version: 8,
    name: 'e2e',
    sources: {},
    layers: [{ id: 'bg', type: 'background', paint: { 'background-color': bg } }],
  };
}

async function interceptStyles(page: Page) {
  const requested: string[] = [];
  await page.route('https://tiles.openfreemap.org/**', (route) => {
    const url = route.request().url();
    requested.push(url);
    if (/\/styles\/(dark|positron)$/.test(url)) {
      return route.fulfill({
        contentType: 'application/json',
        body: JSON.stringify(style(url.endsWith('dark') ? '#0B1220' : '#F6F8FB')),
      });
    }
    return route.abort();
  });
  return requested;
}

for (const scheme of ['dark', 'light'] as const) {
  test(`${scheme}: the route renders on the map with the OSM credit`, async ({ page }) => {
    await page.emulateMedia({ colorScheme: scheme });
    const requested = await interceptStyles(page);
    await page.goto('/');
    await expect(page.locator('html')).toHaveAttribute('data-theme', scheme);

    const figure = card(page).locator('figure.route-map');
    await expect(figure).toHaveAttribute('data-map', 'tiles', { timeout: 15_000 });
    expect(requested).toContain(
      `https://tiles.openfreemap.org/styles/${scheme === 'dark' ? 'dark' : 'positron'}`,
    );
    await expect(figure.locator('.maplibregl-ctrl-attrib')).toContainText(
      'OpenStreetMap contributors',
    );
    await expect(figure.locator('.route-marker-start')).toHaveCount(1);
    await expect(figure.locator('.route-marker-finish')).toHaveCount(1);

    const results = await new AxeBuilder({ page })
      .include('figure.route-map')
      .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa'])
      .analyze();
    const serious = results.violations.filter((v) =>
      ['serious', 'critical'].includes(v.impact ?? ''),
    );
    expect(serious, JSON.stringify(serious, null, 2)).toEqual([]);
  });
}

test('falls back to the SVG route when the map style cannot load', async ({ page }) => {
  await page.route('https://tiles.openfreemap.org/**', (route) => route.abort());
  await page.goto('/');
  const figure = card(page).locator('figure.route-map');
  await expect(figure.getByTestId('route-svg')).toBeVisible();
  await expect(figure.getByText('Offline: route shown without map tiles.')).toBeVisible();
  await expect(figure.getByTestId('route-map-gl')).toHaveCount(0);
});

test('going offline keeps the route as an SVG on a plain background', async ({ page, context }) => {
  await interceptStyles(page);
  await page.goto('/');
  const figure = card(page).locator('figure.route-map');
  await expect(figure).toBeVisible();
  await context.setOffline(true);
  await expect(figure.getByTestId('route-svg')).toBeVisible();
  await expect(figure).toHaveAttribute('data-map', 'offline');
  await context.setOffline(false);
});

test('MAP-003: hiding the start and finish redraws a shorter route', async ({ page }) => {
  await page.route('https://tiles.openfreemap.org/**', (route) => route.abort());
  await page.goto('/');
  const figure = card(page).locator('figure.route-map');
  const line = figure.locator('.route-line');
  await expect(line).toBeVisible();
  const before = await line.getAttribute('d');

  const trim = figure.getByLabel('Hide start and finish');
  await expect(trim).toHaveValue('0');
  await trim.selectOption({ label: '500 m' });
  await expect(figure).toHaveAttribute('data-trim', '500');
  await expect(line).not.toHaveAttribute('d', before ?? '');

  // The choice survives a reload; Off restores the full line.
  await page.reload();
  await expect(figure.getByLabel('Hide start and finish')).toHaveValue('500');
  await figure.getByLabel('Hide start and finish').selectOption({ label: 'Off' });
  await expect(figure.locator('.route-line')).toHaveAttribute('d', before ?? '');
});

test.describe('MAP-031: full-screen route map', () => {
  for (const scheme of ['dark', 'light'] as const) {
    test(`${scheme}: expand shows markers, pace colours and a legend; Escape and Close return focus`, async ({
      page,
    }) => {
      await page.emulateMedia({ colorScheme: scheme });
      await interceptStyles(page);
      await page.goto('/');
      const figure = card(page).locator('figure.route-map');
      await expect(figure).toHaveAttribute('data-map', 'tiles', { timeout: 15_000 });

      const expand = figure.getByRole('button', { name: 'Full screen' });
      await expand.click();
      const dialog = page.getByRole('dialog', { name: 'Route' });
      await expect(dialog).toBeVisible();
      await expect(dialog.getByRole('button', { name: 'Close' })).toBeFocused();
      await expect(dialog).toHaveAttribute('data-map', 'tiles', { timeout: 15_000 });
      await expect(dialog).toHaveAttribute('data-mode', 'pace');
      await expect(dialog.locator('.route-split').first()).toBeAttached();
      await expect(dialog.getByRole('list', { name: 'Pace colours' })).toContainText('Easy');
      await expect(dialog.locator('.maplibregl-ctrl-attrib')).toContainText(
        'OpenStreetMap contributors',
      );

      const results = await new AxeBuilder({ page })
        .include('[data-testid="route-full"]')
        .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa'])
        .analyze();
      const serious = results.violations.filter((v) =>
        ['serious', 'critical'].includes(v.impact ?? ''),
      );
      expect(serious, JSON.stringify(serious, null, 2)).toEqual([]);

      // Plain line hides the legend.
      await dialog.getByRole('radio', { name: 'Plain line' }).check();
      await expect(dialog).toHaveAttribute('data-mode', 'plain');
      await expect(dialog.getByRole('list', { name: 'Pace colours' })).toHaveCount(0);

      await page.keyboard.press('Escape');
      await expect(dialog).toHaveCount(0);
      await expect(expand).toBeFocused();

      await expand.click();
      await page.getByRole('dialog').getByRole('button', { name: 'Close' }).click();
      await expect(page.getByRole('dialog')).toHaveCount(0);
      await expect(expand).toBeFocused();
    });
  }

  test('without tiles the full-screen route is an SVG with markers and pace colours', async ({
    page,
  }) => {
    await page.route('https://tiles.openfreemap.org/**', (route) => route.abort());
    await page.goto('/');
    await card(page).getByRole('button', { name: 'Full screen' }).click();
    const dialog = page.getByRole('dialog', { name: 'Route' });
    await expect(dialog.getByTestId('route-svg')).toBeVisible();
    await expect(dialog.getByTestId('route-split-svg').first()).toBeVisible();
    await expect(dialog.locator('.route-line-band').first()).toBeAttached();
    await expect(dialog.getByText('Offline: route shown without map tiles.')).toBeVisible();
    await expect(dialog.getByTestId('route-map-gl')).toHaveCount(0);
  });
});

test('MAP-031: the activity list shows offline SVG route thumbnails', async ({ page }) => {
  // No tile host is reachable: thumbnails never need one.
  await page.route('https://tiles.openfreemap.org/**', (route) => route.abort());
  await page.goto('/#progress/runs');
  const list = page
    .locator('section.card')
    .filter({ has: page.getByRole('heading', { level: 2, name: 'Recent activities' }) });
  await expect(list.getByTestId('route-thumb').first()).toBeVisible();
  await expect(list.locator('canvas, .maplibregl-map')).toHaveCount(0);
});
