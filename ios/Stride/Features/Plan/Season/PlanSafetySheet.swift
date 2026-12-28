import StrideEngine
import SwiftUI

/// What was changed to keep a new plan safe (Android `PlanSafetySheet`, #1088): each run or week, what it was, what it is
/// now and why. The list is the engine's.
struct PlanSafetySheet: View {
    let lines: [SafetyLine]
    let onClose: () -> Void

    var body: some View {
        NavigationStack {
            FloodlitPage {
                VStack(alignment: .leading, spacing: FloodlitSpacing.large) {
                    CheckInLine(PlanSeasonText.safetyText)
                    ForEach(Array(lines.enumerated()), id: \.offset) { _, line in
                        PlanSafetyRow(line: line)
                    }
                }
            }
            .background(FloodlitColors.background.color.ignoresSafeArea())
            .navigationTitle(PlanSeasonText.safetyTitle)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(PlanSeasonText.close, action: onClose)
                        .accessibilityIdentifier(PlanSeasonID.safetyClose)
                }
            }
        }
        .accessibilityIdentifier(PlanSeasonID.safety)
    }
}

/// One changed run, or a whole week.
struct PlanSafetyRow: View {
    let line: SafetyLine

    var body: some View {
        FloodlitCard(title: PlanSeasonText.safetyPlace(line)) {
            VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
                CheckInLine(PlanPageText.before(line.before ?? PlanPageText.restDay), isQuiet: true)
                CheckInLine(PlanPageText.now(line.after ?? PlanPageText.restDay), weight: .semiBold)
                CheckInLine(PlanSeasonText.safetyReasons(line))
            }
        }
        .accessibilityElement(children: .combine)
    }
}
