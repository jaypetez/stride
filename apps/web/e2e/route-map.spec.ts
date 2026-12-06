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
