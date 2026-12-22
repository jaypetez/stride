# iOS accessibility (IOS-061)

How the iPhone and iPad app is held to accessibility, what CI checks, and what
a person still checks by hand. Android's counterpart is ANDX-017.

## What CI checks

Every check runs in the `iOS` workflow (`.github/workflows/ios.yml`) on the
iPhone 17 Pro and the iPad Pro 13-inch simulators. There is no Mac in
development (ADR 0012), so the run is the proof.

| Check | Where | Light | Dark |
|---|---|---|---|
| `performAccessibilityAudit()` per top-level screen: contrast, element detection, hit region, element description, traits | each feature's UI tests (`TodayUITests`, `PlanUITests`, `FitnessUITests`, `RunsUITests`, `RacesUITests`, `YouUITests`, `CoachUITests`, `MethodsUITests`, `OnboardingUITests`, `ConnectGarminUITests`, `AppShellUITests`) | yes, scrolled screenfuls too | — |
| The same audit on the top screenful of Today, Plan, Progress (Overview, Runs, Records) and You | `TopLevelDarkModeAuditTests` | — | yes |
| Dynamic Type and clipped text (the audit grows the text) | the feature UI tests | yes | not repeated: colour does not change layout |
| Brand colour pairs meet WCAG contrast | `DesignSystemTests`, `scripts/brand-tokens.test.ts` | yes | yes |
| Design system at the largest accessibility text size | `DesignSystemSnapshotTests` | yes | yes |
| Design system with Bold Text on | `DesignSystemSnapshotTests` | iPhone | iPad |
| Bold Text weight steps, and a live change of the setting | `BoldTextTests` | n/a | n/a |
| High-contrast colour set reaches WCAG AAA | `DesignSystemTests`, `scripts/brand-tokens.test.ts` | yes | yes |
| Asset catalog has each token's High Contrast value, and SwiftUI picks it | `DesignSystemTests`, `scripts/brand-ios.test.mjs` | yes | yes |
| Design system with Increase Contrast on | `DesignSystemSnapshotTests` | iPhone | iPhone |

The ignores are all in `ios/StrideUITests/AuditRules.swift`, each with its
reason and the run that showed it: text under a bar's glass or Progress's
pinned view switch, sidebar rows (audited by `AppShellUITests`), and on iPad
the "Potentially inaccessible text" reports that name no element. A flaky
audit is quarantined per [flaky-tests.md](flaky-tests.md), never re-run into
green (#944, #956).

## Reduce Motion, Bold Text, Increase Contrast

- **Reduce Motion: honoured.** The app has one animation of its own, the
  Methods page scrolling to a section a link names; with Reduce Motion it
  jumps instead (`MethodsScreenContent`). Charts are drawn without animation,
  and the system's own transitions follow the setting.
- **Bold Text: honoured.** SwiftUI does not swap a bundled face named with
  `Font.custom` for a heavier one, so `StrideFont` (`Theme.swift`) returns a
  `StrideFontStyle` and the matching `.font(_:)` modifier reads
  `\.legibilityWeight`, which SwiftUI keeps equal to the setting. Each weight
  steps up once: Inter regular → semi-bold → bold, Barlow Condensed semi-bold →
  bold. **Text that is already bold does not change**: no heavier face is
  bundled, and that includes most headlines and stat values, whose default is
  Barlow Condensed bold. `BoldTextTests` checks the steps and that a running
  view changes font and keeps its state; `DesignSystemSnapshotTests` has Bold
  Text snapshots of the showcase. A new view gets this from
  `.font(StrideFont.…)`; never call `Font.custom` in a view.
- **Increase Contrast: honoured.** `assets/brand/tokens.json` carries a
  second colour set, `highContrast`, with the same keys as the normal light,
  dark and chart colours. `scripts/brand-ios.mjs` writes it into every asset
  catalog colour as Xcode's "High Contrast" variant of the light and the dark
  appearance, so iOS swaps the colours itself while the setting is on: there
  is no Swift code for it, and a view gets it from `ColorToken.color` /
  `.uiColor` like any other colour. With the setting off nothing changes.
  - **What it guarantees** (checked in light and dark by
    `scripts/brand-tokens.test.ts` and `DesignSystemTests`): every body-text
    pair in `a11y.bodyText` reaches 7:1 (WCAG AAA); `a11y.largeTextAndIcons`
    reaches 4.5:1 (AAA for large text); borders, focus and danger marks
    (`highContrast.a11y.nonText`) and every chart colour reach 4.5:1 on bg and
    surface; chart axis labels 7:1; the chart grid 3:1.
  - **How the colours were picked** (the rule is in the token file's
    `highContrast.description`): each colour keeps its hue and moves along
    that hue's Tailwind steps away from the background. Backgrounds, the brand
    fills (cyan, lime, amber) and the text on them stay. Every other UI colour
    moves at least one step, so the setting is visible, and further until its
    pairs pass. Chart colours move only as far as their thresholds need.
  - **Changing a colour:** edit both sets in `tokens.json`, run
    `pnpm brand:ios`, and keep `scripts/brand-tokens.test.ts` green.
  - **Not covered:** Android and web do not read `highContrast` yet. Colours
    the system draws (bars, sheets, SF Symbols in system controls) follow the
    setting on their own. One UIKit border, on the full-screen map's
    markers (`RouteFullMap`, `layer.borderColor`), takes its colour when the
    marker is made, so it changes with the next marker, not the moment the
    setting changes.

## Manual VoiceOver pass

Not automated. Run it on a device or simulator in demo mode with VoiceOver on,
over the demo journeys, and record what was found and fixed here.

| Journey | Date | Device | Found | Fixed in |
|---|---|---|---|---|
| Onboarding | | | | |
| Today | | | | |
| A run (from Runs, with its route and map) | | | | |
| The plan (builder form, a week, a day's steps) | | | | |
| Check-in (plan changes banner → illness check-in → result) | | | | |

For each journey, check that every control says what it does and its state,
that the reading order follows the screen, that charts are read through their
text alternative (the VDOT table, the metric pages' summaries), and that
nothing on screen is skipped or read twice.
