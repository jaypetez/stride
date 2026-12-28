import StrideEngine
import SwiftUI

/// A session's status (Android `StatusMark`): its glyph and its word. The word carries the status, so the glyph is
/// decorative; inside the session's element VoiceOver reads the word with the session.
struct PlanStatusMark: View {
    let status: PlanSessionStatus

    var body: some View {
        HStack(spacing: Spacing.step2) {
            PlanStatusGlyph(status: status)
                .frame(width: Spacing.step5, height: Spacing.step5)
                .accessibilityHidden(true)
            Text(PlanAdaptText.status(status))
                .font(StrideFont.body(TypeScale.small, weight: .semiBold))
                .foregroundStyle(BrandColors.text.color)
        }
    }
}

/// The status glyph (Android `StatusGlyph`): completed a lime check, partial a half-filled lane, missed a slate
/// strike through a ring, skipped a ring with a bar, pending an empty ring. Mirrored right to left.
struct PlanStatusGlyph: View {
    let status: PlanSessionStatus
    @Environment(\.layoutDirection) private var direction

    private var ink: Color {
        switch status {
        case .completed, .partial: ChartColors.form.color
        case .missed, .skipped, .pending: ChartColors.axis.color
        }
    }

    var body: some View {
        Canvas { context, size in
            let stroke: CGFloat = 2
            let width = size.width
            let height = size.height
            let rtl = direction == .rightToLeft
            let ring = Path(ellipseIn: CGRect(origin: .zero, size: size).insetBy(dx: stroke / 2, dy: stroke / 2))
            switch status {
            case .completed:
                var check = Path()
                check.move(to: CGPoint(x: width * 0.1, y: height * 0.55))
                check.addLine(to: CGPoint(x: width * 0.4, y: height * 0.85))
                check.addLine(to: CGPoint(x: width * 0.9, y: height * 0.15))
                context.stroke(
                    check, with: .color(ink),
                    style: StrokeStyle(lineWidth: stroke * 1.25, lineCap: .round, lineJoin: .round))
            case .partial:
                let lane = CGRect(x: stroke / 2, y: height * 0.25, width: width - stroke, height: height * 0.5)
                context.stroke(Path(lane), with: .color(ink), lineWidth: stroke)
                let half = CGRect(x: rtl ? width / 2 : 0, y: height * 0.25, width: width / 2, height: height * 0.5)
                context.fill(Path(half), with: .color(ink))
            case .missed:
                context.stroke(ring, with: .color(ink), lineWidth: stroke)
                var strike = Path()
                strike.move(to: CGPoint(x: width * (rtl ? 0.2 : 0.8), y: height * 0.2))
                strike.addLine(to: CGPoint(x: width * (rtl ? 0.8 : 0.2), y: height * 0.8))
                context.stroke(strike, with: .color(ink), style: StrokeStyle(lineWidth: stroke, lineCap: .round))
            case .skipped:
                context.stroke(ring, with: .color(ink), lineWidth: stroke)
                var bar = Path()
                bar.move(to: CGPoint(x: width * 0.3, y: height / 2))
                bar.addLine(to: CGPoint(x: width * 0.7, y: height / 2))
                context.stroke(bar, with: .color(ink), style: StrokeStyle(lineWidth: stroke, lineCap: .round))
            case .pending:
                context.stroke(ring, with: .color(ink), lineWidth: stroke)
            }
        }
    }
}

/// What the Plan page says of a session. One that was run in a week too long ago to know more has no status at all, and
/// its run can still be unlinked.
struct PlanSessionStanding: Equatable {
    let status: PlanSessionStatus
    var hasMark = true
    var canUnlink: Bool

    /// Only the plan view knows of it: the page is not there.
    init(wire: String) {
        status = PlanSessionStatus(wire: wire)
        canUnlink = status != .pending
    }

    /// As the week's page shows it, without a verdict on a day a check-in held.
    init(_ session: PlanWeekSession, isPast: Bool) {
        status =
            switch session.state {
            case .done: .completed
            case .partlyDone: .partial
            case .missed: .missed
            case .skipped: .skipped
            case .today, .planned, .rest: .pending
            }
        let wasRun = session.matchedRunId != nil
        hasMark = PlanPageText.state(session.state, isPast: isPast, wasRun: wasRun) != nil
        canUnlink = wasRun || status != .pending
    }
}

/// A session's marks (Android `SessionActions`): mark it done or skipped, or unlink the run matched to it.
struct PlanSessionMarks: View {
    let canUnlink: Bool
    /// False for a race ahead or held (``StrideEngine/PlanWeekDay/canBeDone(_:change:)``).
    let canBeDone: Bool
    let onMark: (PlanMarkAction) -> Void

    var body: some View {
        if canBeDone {
            Button(PlanAdaptText.markDone) { onMark(.done) }
                .accessibilityIdentifier(PlanID.mark(.done))
        }
        Button(PlanAdaptText.markSkipped) { onMark(.skipped) }
            .accessibilityIdentifier(PlanID.mark(.skipped))
        if canUnlink {
            Button(PlanAdaptText.markUnlink) { onMark(.unlink) }
                .accessibilityIdentifier(PlanID.mark(.unlink))
        }
    }
}

/// The session's actions button: 44 pt, named with the session and its day. The same marks open on a long press
/// of the session (its context menu).
struct PlanSessionMenu: View {
    let title: String
    let date: String
    let key: String
    let canUnlink: Bool
    let canBeDone: Bool
    let onMark: (PlanMarkAction) -> Void

    var body: some View {
        Menu {
            PlanSessionMarks(canUnlink: canUnlink, canBeDone: canBeDone, onMark: onMark)
        } label: {
            Image(systemName: "ellipsis")
                .font(.body.weight(.semibold))
                .foregroundStyle(BrandColors.accentText.color)
                .frame(minWidth: Spacing.step10, minHeight: Spacing.step10)
                .contentShape(Rectangle())
                .hoverEffect(.highlight)
        }
        .accessibilityLabel(PlanAdaptText.sessionActions(title, day: PlanDates.day(date)))
        .accessibilityIdentifier(PlanID.sessionActions(key))
    }
}
