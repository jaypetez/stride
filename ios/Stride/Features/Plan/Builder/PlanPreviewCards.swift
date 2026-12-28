import StrideEngine
import SwiftUI

/// What the plan on the form would be, to read before it is made: the days a check-in keeps light, the season by week
/// and what was changed to keep it safe. The engine makes the same plan again when it is saved.
struct PlanPreviewCards: View {
    let model: PlanModel
    @State private var showsSafety = false

    var body: some View {
        if model.isPreviewing {
            LoadingState(label: PlanBuilderText.working)
                .accessibilityIdentifier(PlanID.previewing)
        } else if model.previewFailed {
            FloodlitCard(title: PlanBuilderText.previewFailed) {
                StrideButton(PlanText.tryAgain, kind: .text) { Task { await model.retryPreview() } }
                    .accessibilityIdentifier(PlanID.previewRetry)
            }
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(PlanID.previewFailed)
        } else if let preview = model.preview {
            if !preview.fits {
                noPlan(preview.refusals)
            }
            if let race = preview.heldRace {
                FloodlitCard(title: PlanBuilderText.raceHeldTitle) { CheckInLine(race) }
                    .accessibilityElement(children: .combine)
                    .accessibilityIdentifier(PlanID.heldRace)
            }
            if !preview.lightDays.isEmpty {
                PlanLightDaysCard(days: preview.lightDays)
            }
            if let season = preview.season {
                PlanPreviewSeason(season: season)
                if !season.safety.isEmpty { safety(season.safety) }
            }
        }
    }

    private func noPlan(_ reasons: [String]) -> some View {
        FloodlitCard(title: PlanBuilderText.noPlanTitle) {
            ForEach(reasons, id: \.self) { CheckInLine($0) }
        }
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier(PlanID.noPlan)
    }

    private func safety(_ lines: [SafetyLine]) -> some View {
        RowGroup {
            LinkRow(
                PlanSeasonText.safetyTitle, subtitle: PlanBuilderText.safety(lines.count),
                icon: .system("checkmark.shield")
            ) { showsSafety = true }
            .accessibilityIdentifier(PlanSeasonID.safetyOpen)
        }
        .fullScreenCover(isPresented: $showsSafety) {
            PlanSafetySheet(lines: lines) { showsSafety = false }
        }
    }
}

/// The days of the new plan that stay short, easy or free, and what they would have been.
private struct PlanLightDaysCard: View {
    let days: [LightDay]

    var body: some View {
        FloodlitCard(title: PlanBuilderText.lightTitle) {
            CheckInLine(PlanBuilderText.lightText)
            ForEach(days, id: \.date) { day in
                VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
                    CheckInLine(PlanDates.day(day.date), weight: .semiBold)
                    CheckInLine(PlanPageText.now(day.after ?? PlanPageText.restDay))
                    CheckInLine(PlanPageText.before(day.before ?? PlanPageText.restDay), isQuiet: true)
                }
                .accessibilityElement(children: .combine)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(PlanID.lightDays)
    }
}

/// The season as bars, and what each part of it is for.
private struct PlanPreviewSeason: View {
    let season: PlanSeason

    var body: some View {
        FloodlitCard(title: PlanSeasonText.title, subtitle: PlanBuilderText.planned(season.plannedText)) {
            SeasonBars(
                weeks: season.bars.map(bar), summary: season.summary, height: 120,
                startLabel: season.bars.first.map { PlanSeasonText.week($0.weekNumber) },
                endLabel: season.bars.last.map { PlanSeasonText.week($0.weekNumber) })
            VStack(alignment: .leading, spacing: FloodlitSpacing.xSmall) {
                ForEach(season.parts, id: \.weekNumbers) { part in
                    if let first = part.weekNumbers.min(), let last = part.weekNumbers.max() {
                        CheckInLine(PlanBuilderText.part(part.name, weeks: first...last))
                    }
                }
                if let biggest = season.biggest {
                    CheckInLine(PlanSeasonText.biggest(biggest), isQuiet: true)
                }
                if let race = season.race {
                    CheckInLine(PlanSeasonText.raceDot(race), isQuiet: true)
                }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(PlanID.previewSeason)
    }

    private func bar(_ bar: PlanSeason.Bar) -> SeasonBar {
        SeasonBar(
            label: PlanSeasonText.week(bar.weekNumber), planned: bar.plannedKm,
            kind: bar.kind == .race ? .race : .normal)
    }
}
