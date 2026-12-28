import StrideEngine
import SwiftUI

/// The five Daniels paces on one slow-to-fast axis, per km (or mile) and per 400 m.
struct PaceLadderCard: View {
    let ladder: PlanLadderView

    var body: some View {
        StrideCard(title: PlanText.ladderTitle, subtitle: PlanText.ladderSubtitle(ladder.vdotText)) {
            VStack(alignment: .leading, spacing: Spacing.step4) {
                ForEach(ladder.lanes, id: \.letter) { lane in
                    PaceLadderLane(lane: lane, ladder: ladder)
                }
                if let slow = ladder.ticks.first, let fast = ladder.ticks.last {
                    HStack {
                        PlanBodyText("\(slow.label) \(ladder.unit)", muted: true)
                        Spacer()
                        PlanBodyText("\(fast.label) \(ladder.unit)", muted: true)
                    }
                    .accessibilityElement(children: .combine)
                }
            }
            FlowRows(spacing: Spacing.step4) {
                MethodsLink(.paces)
                MethodsLink(.vdot)
            }
        }
    }
}
