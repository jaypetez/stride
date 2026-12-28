import StrideEngine
import SwiftUI

/// One day: the weekday and date (with the today marker), then each session's lane, or "Rest". The date reads as one
/// element and each session as another, so a session's marks stay their own button.
struct PlanDayLane: View {
    let day: PlanDayView
    let paceUnit: String
    /// How the day's sessions stand, by key; one that is missing goes by the plan view's own status.
    var standings: [String: PlanSessionStanding] = [:]
    /// Whether the session with this key may be marked done.
    var canBeDone: (String) -> Bool = { _ in true }
    var onMark: ((String, PlanMarkAction) -> Void)?

    var body: some View {
        HStack(alignment: .top, spacing: Spacing.step3) {
            VStack(alignment: .leading, spacing: Spacing.step1) {
                Text(day.date.map { PlanDates.weekday($0) } ?? PlanText.day(day.day))
                    .font(StrideFont.body(TypeScale.small, weight: day.isToday ? .bold : .semiBold))
                    .foregroundStyle(BrandColors.text.color)
                if let date = day.date {
                    PlanBodyText(PlanDates.shortDate(date), muted: true)
                }
                if day.isToday {
                    TodayMarker()
                }
            }
            .frame(minWidth: Spacing.step11, alignment: .leading)
            .accessibilityElement(children: .combine)
            VStack(alignment: .leading, spacing: Spacing.step3) {
                let runs = day.sessions.filter { !$0.rest }
                if runs.isEmpty {
                    PlanBodyText(PlanText.rest, muted: true)
                }
                ForEach(runs, id: \.index) { session in
                    PlanSessionLane(
                        session: session, paceUnit: paceUnit, date: day.date,
                        known: session.progressKey.flatMap { standings[$0] },
                        canBeDone: session.progressKey.map(canBeDone) ?? true, onMark: onMark)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(Spacing.step3)
        .frame(minHeight: Spacing.step10, alignment: .topLeading)
        .background(
            day.isToday ? BrandColors.surfaceRaised.color : BrandColors.surface.color,
            in: RoundedRectangle(cornerRadius: Radius.medium)
        )
        .overlay {
            RoundedRectangle(cornerRadius: Radius.medium)
                .strokeBorder(day.isToday ? BrandColors.accentText.color : BrandColors.border.color, lineWidth: 1)
        }
        .accessibilityElement(children: .contain)
    }
}

/// A session's lane: its glyph and quality letter, title, status (IOS-047), totals, the Daniels steps and the pace
/// per zone. A dated session opens its page; with `onMark` its marks open from the actions button or a long press.
struct PlanSessionLane: View {
    let session: PlanSessionView
    let paceUnit: String
    var date: String?
    var known: PlanSessionStanding?
    var canBeDone = true
    var onMark: ((String, PlanMarkAction) -> Void)?

    private var standing: PlanSessionStanding { known ?? PlanSessionStanding(wire: session.status) }

    var body: some View {
        HStack(alignment: .top, spacing: Spacing.step2) {
            page
                .contextMenu {
                    if let mark = markAction {
                        PlanSessionMarks(canUnlink: standing.canUnlink, canBeDone: canBeDone, onMark: mark)
                    }
                }
            if let mark = markAction, let date, let key = session.progressKey {
                PlanSessionMenu(
                    title: session.title, date: date, key: key, canUnlink: standing.canUnlink, canBeDone: canBeDone,
                    onMark: mark)
            }
        }
    }

    @ViewBuilder private var page: some View {
        let text =
            details
            .frame(maxWidth: .infinity, alignment: .leading)
            .contentShape(Rectangle())
            .accessibilityElement(children: .combine)
        if let date {
            NavigationLink(value: Route.session(date: date, index: session.index)) { text }
                .buttonStyle(.floodlitPress)
                .accessibilityHint(PlanPageText.openSession)
                .accessibilityIdentifier(PlanID.session("\(date).\(session.index)"))
        } else {
            text
        }
    }

    /// The marks for this session, when it can be marked.
    private var markAction: ((PlanMarkAction) -> Void)? {
        guard let onMark, let key = session.progressKey, date != nil else { return nil }
        return { action in onMark(key, action) }
    }

    private var details: some View {
        VStack(alignment: .leading, spacing: Spacing.step2) {
            HStack(spacing: Spacing.step3) {
                if let glyph = session.glyph {
                    WorkoutGlyphView(glyph: glyph)
                }
                if let quality = session.quality {
                    ZoneBadge(letter: quality, zoneIndex: session.qualityZoneIndex)
                }
                Text(session.title)
                    .font(StrideFont.body(TypeScale.small, weight: .semiBold))
                    .foregroundStyle(BrandColors.text.color)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            if standing.hasMark {
                PlanStatusMark(status: standing.status)
            }
            if let details = session.detailsText {
                PlanBodyText(details, muted: true)
            }
            if let steps = session.stepsText {
                PlanBodyText(steps)
            }
            if !session.paces.isEmpty {
                FlowRows(spacing: Spacing.step3) {
                    ForEach(session.paces, id: \.letter) { pace in
                        HStack(spacing: Spacing.step2) {
                            ZoneBadge(letter: pace.letter, zoneIndex: pace.zoneIndex)
                            PlanBodyText("\(pace.label) \(paceUnit)")
                        }
                    }
                }
            }
        }
    }
}

/// The one lean on the screen: "Today" on a parallelogram in the accent colour.
struct TodayMarker: View {
    var body: some View {
        Text(PlanText.today.uppercased())
            .font(StrideFont.body(TypeScale.xSmall, weight: .bold))
            .foregroundStyle(BrandColors.onAccent.color)
            .padding(.horizontal, Spacing.step3)
            .padding(.vertical, Spacing.step1)
            .background(BrandColors.accent.color, in: LeanShape())
            .accessibilityLabel(PlanText.today)
    }
}
