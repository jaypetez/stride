import { writeFile } from 'node:fs/promises';
import { expect, type Page, test } from '@playwright/test';

/**
 * RACE-015: the Race-day pacing card shows core's hill-adjusted splits for the
 * demo 10k (42:00 on the demo rolling course), switches strategy and units,
 * shows the race-day TSB check and opens a printable wristband. Live mode with
 * an empty store shows core's reason instead of splits.
 */
const card = (page: Page, name: string) =>
  page.locator('section.card').filter({ has: page.getByRole('heading', { level: 2, name }) });

test('demo pacing: hill-adjusted km splits, taper check and wristband', async ({ page }) => {
  await page.goto('/#plan');
  const pacing = card(page, 'Race-day pacing');
  const rows = pacing.locator('tbody tr');
  await expect(rows).toHaveCount(10);
  await expect(rows.nth(2)).toContainText('+3%');
  await expect(rows.nth(5)).toContainText('-3%');
  await expect(rows.nth(9)).toContainText('42:00');
  await expect(pacing.getByText('Demo rolling course')).toBeVisible();
  await expect(pacing.getByText('in taper window')).toBeVisible();

  await pacing.getByRole('button', { name: 'Negative' }).click();
  await expect(pacing.getByRole('button', { name: 'Negative' })).toHaveAttribute(
    'aria-pressed',
    'true',
  );
  await pacing.getByRole('button', { name: 'Per mile' }).click();
  await expect(rows).toHaveCount(7);
  await expect(rows.nth(6)).toContainText('(344 m)');

  await pacing.getByRole('button', { name: 'Wristband' }).click();
  const band = pacing.getByRole('list', { name: /Wristband/ });
  await expect(band.getByRole('listitem')).toHaveCount(7);
  await expect(band.getByRole('listitem').last()).toContainText('42:00');
  await expect(pacing.getByRole('button', { name: 'Print wristband' })).toBeVisible();
});

test('a course GPX replaces the demo course', async ({ page }) => {
  await page.goto('/#plan');
  const pacing = card(page, 'Race-day pacing');
  await expect(pacing.locator('tbody tr')).toHaveCount(10);
  const pts = [
    [37, 10],
    [37.045, 10],
    [37.0899, 10],
  ]
    .map(([lat, ele]) => `<trkpt lat="${lat}" lon="-122"><ele>${ele}</ele></trkpt>`)
    .join('');
  await pacing.getByLabel('Course GPX').setInputFiles({
    name: 'flat.gpx',
    mimeType: 'application/gpx+xml',
    buffer: Buffer.from(`<gpx><trk><trkseg>${pts}</trkseg></trk></gpx>`),
  });
  await expect(pacing.getByText('Course GPX: flat.gpx')).toBeVisible();
  await expect(pacing.locator('tbody tr').nth(2)).not.toContainText('+3%');
});

test('the same GPX can be picked again after Clear course (#1030)', async ({ page }, testInfo) => {
  const file = testInfo.outputPath('course.gpx');
  const pts = [37, 37.045, 37.0899].map(
    (lat) => `<trkpt lat="${lat}" lon="-122"><ele>10</ele></trkpt>`,
  );
  await writeFile(file, `<gpx><trk><trkseg>${pts.join('')}</trkseg></trk></gpx>`);
  await page.goto('/#plan');
  const pacing = card(page, 'Race-day pacing');
  await expect(pacing.locator('tbody tr')).toHaveCount(10);
  // Playwright's setInputFiles always fires a change event. The DevTools call
  // picks like a person does: no event when the input already holds the file.
  const cdp = await page.context().newCDPSession(page);
  const pick = async () => {
    const { root } = await cdp.send('DOM.getDocument');
    const { nodeId } = await cdp.send('DOM.querySelector', {
      nodeId: root.nodeId,
      selector: '.gpx-upload input[type=file]',
    });
    await cdp.send('DOM.setFileInputFiles', { nodeId, files: [file] });
  };
  await pick();
  await expect(pacing.getByText('Course GPX: course.gpx')).toBeVisible();
  await pacing.getByRole('button', { name: 'Clear course' }).click();
  await expect(pacing.getByText('Demo rolling course')).toBeVisible();
  await pick();
  await expect(pacing.getByText('Course GPX: course.gpx')).toBeVisible();
});

test('live mode with no data shows the reason instead of splits', async ({ page }) => {
  await page.goto('/#plan');
  await page.getByRole('button', { name: 'My data' }).click();
  const pacing = card(page, 'Race-day pacing');
  await expect(pacing.getByText(/No goal race set/)).toBeVisible();
  await expect(pacing.locator('table')).toHaveCount(0);
});
