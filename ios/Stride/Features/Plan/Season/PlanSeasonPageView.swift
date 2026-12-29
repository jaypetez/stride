import StrideEngine
import SwiftUI

/// Plan → Season (Android `PlanSeasonPage`): the whole plan as bars, what was changed to keep it safe, when the paces
/// moved, then its weeks under what each part is for. Any week opens in This week. It lays out the engine's season and
/// works nothing out (ADR 0012).
struct PlanSeasonPageView: View {
    let season: PlanSeason
    let page: PlanPage
    var onWeek: (Int) -> Void = { _ in }
    var onSafety: () -> Void = {}

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.large) {
            PlanSeasonCard(season: season, page: page, onWeek: onWeek)
            if !season.safety.isEmpty {
                RowGroup {
                    LinkRow(
                        PlanSeasonText.safetyTitle, subtitle: PlanSeasonText.safetyCount(season.safety.count),
                        icon: .system("checkmark.shield"), action: onSafety
                    )
                    .accessibilityIdentifier(PlanSeasonID.safetyOpen)
                }
            } else if season.nothingChanged {
                FloodlitCard(title: PlanSeasonText.unchangedTitle) {
                    CheckInLine(PlanSeasonText.unchangedText)
                }
                .accessibilityElement(children: .combine)
                .accessibilityIdentifier(PlanSeasonID.unchanged)
            }
            if !season.paceChanges.isEmpty {
                FloodlitCard(title: PlanSeasonText.paceChanges) {
                    ForEach(Array(season.paceChanges.enumerated()), id: \.offset) { _, change in
                        CheckInLine(PlanSeasonText.paceChange(change))
                    }
                }
                .accessibilityElement(children: .contain)
                .accessibilityIdentifier(PlanSeasonID.paceChanges)
            }
            ForEach(season.parts, id: \.weekNumbers) { part in
                PlanSeasonPart(part: part, weeks: weeks(of: part), race: season.race, onWeek: onWeek)
            }
            if !page.changes.history.isEmpty {
                PlanHistoryCard(changes: page.changes)
            }
        }
    }

    private func weeks(of part: PlanSeason.Part) -> [PlanWeekModel] {
        page.weeks.map(\.week).filter { part.weekNumbers.contains($0.weekNumber) }
    }
}

/// Planned and done distance, a bar per week; the race week's bar is the running around the race. A tap on a bar opens
/// its week; VoiceOver reads the bars as one chart and opens a week from the list below.
struct PlanSeasonCard: View {
    let season: PlanSeason
    let page: PlanPage
    let onWeek: (Int) -> Void

    var body: some View {
        FloodlitCard(
            title: PlanSeasonText.title, subtitle: PlanPageText.done(season.doneText, of: season.plannedText)
        ) {
            SeasonBars(
                weeks: season.bars.map(bar), summary: season.summary, height: 120,
                startLabel: page.weeks.first.map { PlanDates.shortDate($0.week.startDate) },
                endLabel: page.weeks.last.map { PlanDates.shortDate($0.week.endDate) }
            )
            .overlay {
                HStack(spacing: 0) {
                    ForEach(season.bars, id: \.weekNumber) { bar in
                        Color.clear
                            .contentShape(Rectangle())
                            .onTapGesture { onWeek(bar.weekNumber) }
                    }
                }
                .accessibilityHidden(true)
            }
            VStack(alignment: .leading, spacing: FloodlitSpacing.xSmall) {
                if let biggest = season.biggest {
                    CheckInLine(PlanSeasonText.biggest(biggest), isQuiet: true)
                }
                if let race = season.race {
                    CheckInLine(PlanSeasonText.raceDot(race), isQuiet: true)
                }
            }
            MethodsLink(.season)
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(PlanSeasonID.card)
    }

    private func bar(_ bar: PlanSeason.Bar) -> SeasonBar {
        let week = page.weeks.first { $0.week.weekNumber == bar.weekNumber }?.week
        let totals = week.map { PlanSeasonText.distance($0.totals) }
        let kind: SeasonBar.Kind =
            switch bar.kind {
            case .normal: .normal
            case .current: .current
            case .race: .race
            }
        return SeasonBar(
            label: [PlanSeasonText.week(bar.weekNumber), totals].compactMap { $0 }.joined(separator: ", "),
            planned: bar.plannedKm, done: bar.doneKm, kind: kind)
    }
}

/// A part of the plan: what it is for, then its weeks.
struct PlanSeasonPart: View {
    let part: PlanSeason.Part
    let weeks: [PlanWeekModel]
    let race: PlanSeason.Race?
    let onWeek: (Int) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
            VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
                Text(part.name)
                    .font(StrideFont.body(TypeScale.large, weight: .bold))
                    .foregroundStyle(FloodlitColors.text.color)
                    .accessibilityAddTraits(.isHeader)
                if let purpose = PlanPageText.purpose(part.phase) {
                    CheckInLine(purpose, isQuiet: true)
                }
            }
            .ownHeight()
            ForEach(weeks, id: \.weekNumber) { week in
                PlanSeasonWeekRow(week: week, race: race?.weekNumber == week.weekNumber ? race : nil) {
                    onWeek(week.weekNumber)
                }
            }
        }
    }
}

/// One week of the season: its dates, its distance planned and done, and "this week" on today's.
struct PlanSeasonWeekRow: View {
    let week: PlanWeekModel
    let race: PlanSeason.Race?
    let onOpen: () -> Void

    private var quiet: Color { (week.isCurrent ? FloodlitColors.text : FloodlitColors.textMuted).color }

    var body: some View {
        Button(action: onOpen) {
            HStack(spacing: FloodlitSpacing.small) {
                VStack(alignment: .leading, spacing: FloodlitSpacing.xSmall) {
                    Text(PlanSeasonText.heading(week))
                        .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                        .foregroundStyle(FloodlitColors.text.color)
                    line(
                        PlanPageText.weekDates(PlanDates.shortDate(week.startDate), PlanDates.shortDate(week.endDate)))
                    if let race {
                        line(PlanSeasonText.withRace(race.raceText))
                    }
                    line(PlanSeasonText.distance(week.totals))
                    if week.totals.doneRuns > 0 {
                        PlanTrack(fraction: week.totals.doneFraction, color: ChartColors.form.color)
                    }
                }
                .multilineTextAlignment(.leading)
                .ownHeight()
                .frame(maxWidth: .infinity, alignment: .leading)
                GlyphImage(.system("chevron.forward"), size: 14)
                    .foregroundStyle(quiet)
            }
            .padding(.horizontal, FloodlitSpacing.large)
            .padding(.vertical, FloodlitSpacing.medium)
            .frame(minHeight: 56)
            .background(
                (week.isCurrent ? FloodlitColors.todayContainer : FloodlitColors.surface).color,
                in: RoundedRectangle(cornerRadius: FloodlitRadius.large)
            )
            .contentShape(Rectangle())
        }
        .buttonStyle(.floodlitPress)
        .accessibilityElement(children: .combine)
        .accessibilityHint(PlanSeasonText.open)
        .accessibilityIdentifier(PlanSeasonID.week(week.weekNumber))
    }

    private func line(_ text: String) -> some View {
        Text(UnitText.unbroken(text))
            .font(StrideFont.body(TypeScale.small))
            .foregroundStyle(quiet)
            .accessibilityLabel(text)
    }
}

/// The changes before the newest one, the last three until all are asked for.
struct PlanHistoryCard: View {
    let changes: PlanChanges
    @State private var showsAll = false

    private static let shown = 3

    var body: some View {
        FloodlitCard(title: PlanSeasonText.history) {
            ForEach(changes.history.prefix(showsAll ? changes.history.count : Self.shown), id: \.key) { change in
                VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
                    CheckInLine(
                        PlanPageText.headline(change, isRebuilt: changes.rebuilt.contains(change.key)),
                        weight: .semiBold)
                    CheckInLine(PlanDates.day(change.date), isQuiet: true)
                    ForEach(change.reasons, id: \.self) { CheckInLine(PlanPageText.reason($0)) }
                }
                .accessibilityElement(children: .combine)
            }
            if changes.history.count > Self.shown {
                StrideButton(showsAll ? PlanSeasonText.historyLess : PlanSeasonText.historyAll, kind: .text) {
                    showsAll.toggle()
                }
                .accessibilityIdentifier(PlanSeasonID.historyMore)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(PlanSeasonID.history)
    }
}
