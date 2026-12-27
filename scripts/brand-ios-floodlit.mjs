// The Floodlit side of the iOS design system (IOS-110): the `floodlit` block of assets/brand/tokens.json as Swift, next
// to the Night track tokens that scripts/brand-ios.mjs writes and that every screen not redesigned yet still uses.
// Pure: tokens in, colour rows and file content out.
//
// Which role takes which colour when `floodlit.color` does not list it follows Android's Theme.kt, so both apps draw the
// same. With Increase Contrast on, text, lines and actions take tokens.json `highContrast`; surfaces stay as they are.
// FloodlitTokenTests holds every pair to WCAG contrast.

export const FLOODLIT_FILE = 'ios/Stride/DesignSystem/Floodlit/FloodlitTokens.generated.swift';

const hex = (h) => {
  if (!/^#[0-9A-F]{6}$/.test(h ?? '')) throw new Error(`not an uppercase #RRGGBB colour: ${h}`);
  return `0x${h.slice(1)}`;
};
const cap = (s) => `${s[0].toUpperCase()}${s.slice(1)}`;

/** Swift names of the size keys: SwiftLint wants three characters or more. */
const SIZES = {
  xxs: 'xxSmall',
  xs: 'xSmall',
  sm: 'small',
  md: 'medium',
  lg: 'large',
  xl: 'xLarge',
  xxl: 'xxLarge',
  '2xl': 'xxLarge',
  xxxl: 'xxxLarge',
  screen: 'screen',
  section: 'section',
};
function sizeName(key) {
  if (!Object.hasOwn(SIZES, key)) throw new Error(`no Swift name for the floodlit size "${key}"`);
  return SIZES[key];
}

/**
 * The Floodlit colours as [Swift name, what it is for, light, dark, high-contrast light, high-contrast dark]. The asset
 * is called `floodlit` plus the name.
 */
export function floodlitColors(tokens) {
  const { dark, light } = tokens.floodlit.color;
  const { onHero, onHeroMuted } = tokens.floodlit.gradient;
  const { color, highContrast } = tokens;
  const more = highContrast.color;
  const { ramp } = color;
  /** The same with Increase Contrast on. */
  const fill = (name, doc, l, d) => [name, doc, l, d, l, d];
  return [
    fill('background', 'The page.', light.bg, dark.bg),
    fill('surface', 'Cards and rows, on the page.', light.surface, dark.surface),
    fill(
      'surfaceRaised',
      'Tiles inside a card, and sheets.',
      light.surfaceRaised,
      dark.surfaceRaised,
    ),
    fill('surfaceHigh', 'What lies above a tile.', light.surface, dark.surfaceHigh),
    fill(
      'track',
      'Tonal buttons, empty tracks and skeletons.',
      color.light.border,
      color.dark.border,
    ),
    fill(
      'control',
      'Things you press that are not buttons: switch tracks, tiles, chips.',
      light.control,
      dark.control,
    ),
    fill(
      'accentContainer',
      'The selected segment or chip.',
      light.accentContainer,
      dark.accentContainer,
    ),
    fill('todayContainer', "The plan's today row.", light.todayContainer, dark.todayContainer),
    ['text', 'Text.', color.light.text, dark.text, more.light.text, more.dark.text],
    [
      'textMuted',
      'Quiet text.',
      color.light.textMuted,
      dark.textMuted,
      more.light.textMuted,
      more.dark.textMuted,
    ],
    [
      'outline',
      'The edge of an empty check or field.',
      ramp.neutral['400'],
      dark.outline,
      more.light.border,
      more.dark.border,
    ],
    [
      'action',
      'What can be pressed: links, icons and the main button. Nothing else is cyan.',
      color.light.accentText,
      color.dark.accentText,
      more.light.accentText,
      more.dark.accentText,
    ],
    fill('onAction', 'Text on `action`.', light.surface, color.dark.onAccent),
    [
      'onAccentContainer',
      'Text on `accentContainer`.',
      ramp.cyan['800'],
      dark.text,
      more.light.accentText,
      more.dark.text,
    ],
    fill('onHero', 'Text on a hero.', onHero, onHero),
    ['onHeroMuted', 'Quiet text on a hero.', onHeroMuted, onHeroMuted, onHero, onHero],
    ...heroTones(tokens).flatMap(({ name, start, end, accent }) => [
      fill(`hero${cap(name)}Start`, `The ${name} hero's top leading corner.`, start, start),
      fill(`hero${cap(name)}End`, `The ${name} hero's bottom trailing corner.`, end, end),
      fill(`hero${cap(name)}Accent`, `The ${name} hero's tag and main button.`, accent, accent),
    ]),
  ];
}

/** The four hero tones. Lime means "go", so only that one has it (Android `HeroTone`). */
function heroTones({ color: { ramp }, floodlit: { gradient } }) {
  const tone = (name, accent) => {
    const [start, end] = gradient[`hero${cap(name)}`];
    return { name, start, end, accent };
  };
  return [
    tone('go', ramp.lime['400']),
    tone('caution', ramp.amber['400']),
    tone('stop', ramp.danger['200']),
    tone('calm', ramp.cyan['200']),
  ];
}

const assetName = (name) => `floodlit${cap(name)}`;

/** [asset name, light, dark, { light, dark } high contrast] of every colour set the asset catalog needs. */
export const floodlitColorSets = (tokens) =>
  floodlitColors(tokens).map(([name, , light, dark, moreLight, moreDark]) => [
    assetName(name),
    light,
    dark,
    { light: moreLight, dark: moreDark },
  ]);

/** SwiftUI's name for a spring's stiffness: seconds for one swing of a mass of 1. */
const response = (stiffness) => Number(((2 * Math.PI) / Math.sqrt(stiffness)).toFixed(4));

export function floodlitSwift(tokens, note) {
  const { spacing, radius, motion, typography } = tokens.floodlit;
  const rows = floodlitColors(tokens);
  const constants = (values) =>
    Object.entries(values)
      .map(([key, points]) => `    static let ${sizeName(key)}: CGFloat = ${points}`)
      .join('\n');
  const step = ({ size, lineHeight }) =>
    `TypeStep(size: ${size}, lineHeight: ${lineHeight}, textStyle: .largeTitle)`;
  const colors = rows.map(
    ([name, doc, light, dark, moreLight, moreDark]) =>
      `    /// ${doc}\n    static let ${name} = ColorToken(assetName: "${assetName(name)}", light: ${hex(light)}, dark: ${hex(dark)}, highContrastLight: ${hex(moreLight)}, highContrastDark: ${hex(moreDark)})`,
  );
  const springs = ['spatial', 'spatialFast', 'effects'].map(
    (key) =>
      `    static let ${key} = MotionSpring(response: ${response(motion[key].stiffness)}, dampingFraction: ${motion[key].damping})`,
  );
  const seconds = Object.entries(motion.millis).map(
    ([key, ms]) => `    static let ${key}: Double = ${ms / 1000}`,
  );
  return `// ${note}
// Source: assets/brand/tokens.json "floodlit".
// swift-format-ignore-file

import CoreGraphics

/// The Floodlit colours (docs/design/revamp/COMPONENTS.md). Redesigned screens use these, never \`BrandColors\`.
enum FloodlitColors {
${colors.join('\n')}
    /// Lime: something achieved, or today. Never something to press.
    static let achievement = BrandColors.accent2
    /// Text on \`achievement\` and on every hero's accent.
    static let onAchievement = BrandColors.onAccent2
    /// Every colour above that has an asset of its own.
    static let all: [ColorToken] = [${rows.map(([name]) => name).join(', ')}]
}

/// Spacing in points (\`floodlit.spacing\`): \`screen\` from the page's edge, \`section\` between two parts of a page.
enum FloodlitSpacing {
${constants(spacing)}
}

/// Corner radii in points (\`floodlit.radius\`): chips and segments medium, tiles large, cards xLarge, the hero xxLarge.
enum FloodlitRadius {
${constants(radius)}
}

/// Sizes of the big numbers in Barlow Condensed (\`floodlit.typography\` and the type scale). They grow with Dynamic Type.
enum NumeralScale {
    /// The one answer on a screen.
    static let hero = ${step(typography.hero)}
    /// A hero that shares its row, e.g. a predicted time.
    static let display = ${step(typography.displayXl)}
    static let metric = TypeScale.display
    static let stat = TypeScale.xxxLarge
    /// Numbers at the end of a row.
    static let row = TypeScale.xLarge
}

/// A spring as SwiftUI takes it: how long one swing lasts in seconds, and how much of it is damped.
struct MotionSpring: Hashable, Sendable {
    let response: Double
    let dampingFraction: Double
}

/// Springs and durations in seconds (\`floodlit.motion\`). Use them through \`StrideMotion\`, which knows Reduce Motion.
enum MotionTokens {
${[...springs, ...seconds].join('\n')}
}
`;
}
