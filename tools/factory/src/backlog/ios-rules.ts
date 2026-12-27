/** Acceptance lines the iPhone and iPad items share (`ios.ts`, `ios-revamp.ts`). */
export const SNAP =
  'Snapshot tests (swift-snapshot-testing) cover the screen on iPhone and iPad, light and dark, and the largest accessibility Dynamic Type size; baselines are recorded on CI (`record-snapshots` workflow input), never by hand';
export const A11Y =
  'Every control has a VoiceOver label, hit targets are at least 44 pt, text scales with Dynamic Type, and the XCUITest `performAccessibilityAudit()` for the screen passes';
export const PARITY_UI =
  'Shows the same numbers as Android for the demo season: values come from the shared engine, the SwiftUI view does no maths';
