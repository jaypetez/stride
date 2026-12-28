import AxeBuilder from '@axe-core/playwright';
import { expect, type Page, test } from '@playwright/test';

/**
 * The way out of a kept illness check-in (#1279), in live mode. The specs share one store,
 * so a stop saved for real would pause the others: here the browser's check-in calls are
 * answered by the test. The routes themselves are tested in apps/api.
 */
async function keptCheckIn(page: Page, training: 'stopped' | 'easy') {
  let held = true;
  const sent: string[] = [];
  await page.route(/\/api\/check-in(\/cleared)?(\?.*)?$/, async (route) => {
    const request = route.request();
    const call = `${request.method()} ${new URL(request.url()).pathname}`;
    if (request.method() !== 'GET') {
      sent.push(`${call} ${request.headers()['content-type']} ${request.postData() ?? ''}`.trim());
      held = false;
      await route.fulfill({ json: { deleted: true, cleared: true } });
      return;
    }
    const until = training === 'easy' ? '2026-07-12' : null;
    await route.fulfill({
      json: { training: held ? training : null, until: held ? until : null, unreadable: false },
    });
  });
  await page.goto('/');
  await page.getByRole('button', { name: 'My data' }).click();
  return sent;
}

async function expectNoSeriousViolations(page: Page) {
  const results = await new AxeBuilder({ page })
    .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'best-practice'])
    .exclude('.powered-by-strava')
    .analyze();
  const serious = results.violations.filter(
    (v) => v.impact === 'serious' || v.impact === 'critical',
  );
  expect(serious.map((v) => ({ id: v.id, nodes: v.nodes.map((n) => n.target) }))).toEqual([]);
}

for (const scheme of ['light', 'dark'] as const) {
  test.describe(`${scheme} colour scheme`, () => {
    test.use({ colorScheme: scheme });

    test('a stop ends with the words of the apps', async ({ page }) => {
      const sent = await keptCheckIn(page, 'stopped');
      const line = page.getByRole('region', { name: 'Health check-in' });
      await expect(line).toContainText('Training is paused.');
      await expect(line).toContainText('call your local emergency number');
      await expect(line.getByRole('button', { name: 'Delete my answer' })).toHaveCount(0);
      await line.getByRole('button', { name: 'A clinician has cleared me' }).click();
      await expectNoSeriousViolations(page);
      await line.getByRole('button', { name: 'Yes, I am cleared to train' }).click();
      await expect(line).toHaveCount(0);
      expect(sent).toEqual([
        'POST /api/check-in/cleared application/json {"confirm":"Yes, I am cleared to train"}',
      ]);
    });

    test('an eased answer can be deleted', async ({ page }) => {
      const sent = await keptCheckIn(page, 'easy');
      const line = page.getByRole('region', { name: 'Health check-in' });
      await expect(line).toContainText('until the end of 2026-07-12');
      await line.getByRole('button', { name: 'Delete my answer' }).click();
      await expect(line.getByText('Delete your answer?').locator('..')).toBeFocused();
      await expectNoSeriousViolations(page);
      // By keyboard, as one who cannot see the page does.
      await page.keyboard.press('Tab');
      await page.keyboard.press('Tab');
      await page.keyboard.press('Enter');
      await expect(line.getByRole('button', { name: 'Delete my answer' })).toBeFocused();
      await page.keyboard.press('Enter');
      await line.getByRole('button', { name: 'Delete', exact: true }).click();
      await expect(line).toHaveCount(0);
      await expect(page.getByRole('textbox', { name: /How do you feel today/ })).toBeFocused();
      await expect(page.getByText('Stride goes back to your plan.')).toBeVisible();
      expect(sent).toEqual(['DELETE /api/check-in application/json']);
    });
  });
}
