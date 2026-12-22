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
- **Increase Contrast: not yet honoured.** The asset catalog's colours have
  light and dark variants but no high-contrast ones. Adding them is a brand
  decision: `assets/brand/tokens.json` would carry the high-contrast values and
  `scripts/brand-ios.mjs` would write them into the catalog. Open item.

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
