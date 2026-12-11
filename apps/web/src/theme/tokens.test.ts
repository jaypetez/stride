import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';
import { THEME_COLOR, THEME_STORAGE_KEY } from './theme';
import { type BrandTokens, routeBandVar, themeVars, tokensToCss } from './tokens';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const WEB = path.resolve(HERE, '../..');
const BRAND = path.resolve(WEB, '../../assets/brand');
const tokens: BrandTokens = JSON.parse(fs.readFileSync(path.join(BRAND, 'tokens.json'), 'utf8'));
const read = (p: string) => fs.readFileSync(p, 'utf8').replace(/\r\n/g, '\n');

describe('design tokens -> CSS (RACE-002)', () => {
  it('tokens.css is generated from assets/brand/tokens.json (run `pnpm --filter @stride/web tokens` on drift)', async () => {
    await expect(tokensToCss(tokens)).toMatchFileSnapshot('./tokens.css');
  });

  it('defines every semantic colour in both themes, Night track dark first', () => {
    const css = tokensToCss(tokens);
    for (const theme of ['dark', 'light'] as const) {
      for (const [name, value] of themeVars(tokens, theme)) {
        expect(css).toContain(`${name}: ${value};`);
      }
    }
    expect(css.indexOf(":root[data-theme='dark']")).toBeLessThan(
      css.indexOf(":root[data-theme='light']"),
    );
    expect(css).toContain('--bg: #0B1220;');
    expect(css).toContain("--font-display: 'Barlow Condensed', Inter, system-ui, sans-serif;");
    expect(css).toContain('--numeric: tabular-nums;');
  });

  it('maps every route pace band id to its tokens.json colour (MAP-002)', () => {
    for (const theme of ['dark', 'light'] as const) {
      const vars = new Map(themeVars(tokens, theme));
      for (const [band, hex] of Object.entries(tokens.chart[theme].routeBands)) {
        const name = routeBandVar(band).slice(4, -1);
        expect(vars.get(name), `${theme} ${band}`).toBe(hex);
      }
    }
    expect(routeBandVar('slow')).toBe('var(--route-band-slow)');
    expect(routeBandVar('T')).toBe('var(--route-band-t)');
  });

  it('never uses Strava orange as a brand colour', () => {
    expect(tokensToCss(tokens)).not.toMatch(/FC5200/i);
  });

  it('keeps the theme-color values in step with the bg tokens', () => {
    expect(THEME_COLOR.dark).toBe(tokens.color.dark.bg);
    expect(THEME_COLOR.light).toBe(tokens.color.light.bg);
  });
});

describe('index.html', () => {
  const html = read(path.join(WEB, 'index.html'));

  it('has the favicon set and theme-color for both schemes', () => {
    expect(html).toContain('rel="icon" href="/favicon.svg" type="image/svg+xml"');
    expect(html).toContain('rel="icon" href="/favicon-32.png"');
    expect(html).toContain('rel="apple-touch-icon" href="/apple-touch-icon.png"');
    expect(html).toContain(`name="theme-color" content="${THEME_COLOR.dark}"`);
    expect(html).toContain(`name="theme-color" content="${THEME_COLOR.light}"`);
  });

  it('pre-paint theme script uses the same storage key and colours', () => {
    expect(html).toContain(`'${THEME_STORAGE_KEY}'`);
    expect(html).toContain(THEME_COLOR.dark);
    expect(html).toContain(THEME_COLOR.light);
  });

  it('loads no fonts or styles from a CDN', () => {
    expect(html).not.toMatch(/fonts\.googleapis|fonts\.gstatic|cdn\./i);
    expect(read(path.join(WEB, 'src/fonts.css'))).not.toMatch(/https?:\/\//);
  });
});

describe('public/ favicons', () => {
  it.each([
    ['favicon.svg', 'favicon/favicon.svg'],
    ['favicon-32.png', 'favicon/favicon-32.png'],
    ['apple-touch-icon.png', 'favicon/apple-touch-icon.png'],
  ])('public/%s is a byte-identical copy of assets/brand/%s', (pub, brand) => {
    expect(fs.readFileSync(path.join(WEB, 'public', pub))).toEqual(
      fs.readFileSync(path.join(BRAND, brand)),
    );
  });
});
