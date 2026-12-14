import StrideEngine
import SwiftUI

/// One week of the agenda (Android `WeekHeader` and `DayLane`): its number, phase and distance, the plan-changes
/// banner when it is this week (IOS-047), then each day.
struct PlanWeekSection: View {
    let week: PlanWeekView
    let view: PlanView
    var adapt: PlanAdaptBannerContent?
    var onMark: ((String, PlanMarkAction) -> Void)?

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step2) {
            header
            if let adapt {
                PlanAdaptBannerCard(content: adapt)
                    .padding(.bottom, Spacing.step3)
            }
            ForEach(week.days, id: \.day) { day in
                PlanDayLane(day: day, paceUnit: view.paceUnit, onMark: onMark)
            }
        }
    }

    private var phase: String {
        week.danielsPhase.map(PlanText.phaseDaniels) ?? PlanText.phase(week.phase)
    }

    private var details: String {
        var parts: [String] = []
        if let distance = week.distanceText { parts.append(distance) }
        if let tss = week.tssText { parts.append(PlanText.weekTss(tss)) }
        if week.isRaceWeek { parts.append(PlanText.raceWeek) }
        return parts.joined(separator: " · ")
    }

    private var header: some View {
        HStack(alignment: .center, spacing: Spacing.step3) {
            VStack(alignment: .leading, spacing: Spacing.step1) {
                Text(week.isCurrent ? PlanText.currentWeek(week.weekNumber) : PlanText.week(week.weekNumber))
                    .font(StrideFont.body(TypeScale.large, weight: .bold))
                    .foregroundStyle(BrandColors.text.color)
                if !details.isEmpty {
                    PlanBodyText(details, muted: true)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            Text(phase)
                .font(StrideFont.body(TypeScale.small, weight: .semiBold))
                .foregroundStyle(BrandColors.text.color)
                .padding(.horizontal, Spacing.step3)
                .padding(.vertical, Spacing.step1)
                .background(BrandColors.surfaceRaised.color, in: Capsule())
        }
        .padding(.top, Spacing.step4)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isHeader)
    }
}

/// One day: the weekday and date (with the today marker), then each session's lane, or "Rest". The date reads as one
/// element and each session as another, so a session's marks stay their own button.
struct PlanDayLane: View {
    let day: PlanDayView
    let paceUnit: String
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
                    PlanSessionLane(session: session, paceUnit: paceUnit, date: day.date, onMark: onMark)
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
/// per zone. With `onMark` and a dated session, its marks open from the actions button or a long press.
struct PlanSessionLane: View {
    let session: PlanSessionView
    let paceUnit: String
    var date: String?
    var onMark: ((String, PlanMarkAction) -> Void)?

    private var status: PlanSessionStatus { PlanSessionStatus(wire: session.status) }

    var body: some View {
        HStack(alignment: .top, spacing: Spacing.step2) {
            details
                .frame(maxWidth: .infinity, alignment: .leading)
                .accessibilityElement(children: .combine)
                .contextMenu {
                    if let mark = markAction {
                        PlanSessionMarks(status: status, onMark: mark)
                    }
                }
            if let mark = markAction, let date, let key = session.progressKey {
                PlanSessionMenu(title: session.title, date: date, key: key, status: status, onMark: mark)
            }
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
            PlanStatusMark(status: status)
            if let details = session.detailsText {
                PlanBodyText(details, muted: true)
            }
            if let steps = session.stepsText {
                PlanBodyText(steps)
            }
            if !session.paces.isEmpty {
                PlanFlow(spacing: Spacing.step3) {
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

/// A parallelogram leaning 12 degrees (the Night track lean), as Android's `TodayMarker` draws it.
struct LeanShape: Shape {
    func path(in rect: CGRect) -> Path {
        let lean = rect.height * 0.21
        var path = Path()
        path.move(to: CGPoint(x: rect.minX + lean, y: rect.minY))
        path.addLine(to: CGPoint(x: rect.maxX, y: rect.minY))
        path.addLine(to: CGPoint(x: rect.maxX - lean, y: rect.maxY))
        path.addLine(to: CGPoint(x: rect.minX, y: rect.maxY))
        path.closeSubpath()
        return path
    }
}
