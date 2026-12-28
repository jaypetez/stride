import StrideEngine
import SwiftUI

/// The plan builder (IOS-128; Android `PlanBuilderScreen`): one page with every choice already made. The hero says what
/// the plan will be, the cards change it, and what the plan would look like stands above "Build my plan". The engine
/// checks and builds the plan.
struct PlanFormView: View {
    @Bindable var model: PlanModel
    let snapshot: PlanSnapshot

    private var isBuild: Bool { model.form.kind == .build }

    var body: some View {
        FloodlitPage {
            if snapshot.doctorFirst {
                NoticeCard(
                    title: OnboardingText.flagTitle, text: OnboardingText.guidance,
                    icon: .system("exclamationmark.triangle"), tone: .critical
                )
                .accessibilityElement(children: .combine)
                .accessibilityIdentifier(PlanID.doctor)
            }
            if snapshot.canRestore { deleted }
            PlanToBeHero(model: model, isCalm: snapshot.doctorFirst)
            PlanGoalCard(model: model, units: snapshot.units)
            if isBuild {
                PlanLengthCard(model: model, defaults: snapshot.defaults)
            } else {
                PlanRaceCard(model: model, earliest: snapshot.defaults.earliestRaceDate)
            }
            PlanRunDaysCard(model: model, snapshot: snapshot)
            if let longRuns = model.longRuns {
                PlanLongRunsCard(model: model, longRuns: longRuns)
            }
            PlanPreviewCards(model: model)
            PlanFormEnd(model: model)
        }
        .scrollDismissesKeyboard(.interactively)
        .task(id: model.previewKey) { await model.refreshPreview() }
    }

    /// The plan was just deleted: the way back stays here until another plan is made.
    private var deleted: some View {
        NoticeCard(
            title: PlanPageText.deleted, text: model.adaptMessage ?? PlanPageText.deletedText,
            icon: .system("trash"), tone: .neutral
        ) {
            StrideButton(PlanPageText.undo, kind: .text) { Task { await model.restore() } }
                .disabled(model.replanning)
                .accessibilityIdentifier(PlanID.restore)
        }
    }
}

/// What the choices below add up to.
private struct PlanToBeHero: View {
    let model: PlanModel
    let isCalm: Bool

    var body: some View {
        if let length = model.length {
            StrideHero(
                tone: isCalm ? .calm : .go, tag: PlanBuilderText.tag, title: title,
                supporting: PlanBuilderText.summary(
                    runDays: model.form.runDays, longRunDay: PlanDates.fullWeekdayName(isoDay: model.form.longRunDay),
                    start: PlanDates.day(length.startDate)),
                number: HeroNumber(
                    value: String(length.weeks), unit: PlanBuilderText.weeksUnit(length.weeks), size: .metric)
            )
            .accessibilityElement(children: .combine)
            .accessibilityIdentifier(PlanID.builderHero)
        }
    }

    private var title: String {
        guard model.form.kind == .race else { return PlanBuilderText.buildTitle }
        return PlanBuilderText.raceTitle(race, PlanDates.day(model.form.raceDate))
    }

    private var race: String {
        guard model.form.distance == .custom else { return PlanText.distance(model.form.distance) }
        let typed = model.form.customDistance.trimmingCharacters(in: .whitespaces)
        guard !typed.isEmpty else { return PlanBuilderText.otherName }
        return PlanBuilderText.otherRace(typed, model.snapshot?.units == .imperial ? "mi" : "km")
    }
}

/// Why it could not be made, and "Build my plan". It is in the page and not pinned under it: at the largest text sizes a
/// pinned bar has no room to grow, and here it comes after what the plan would be.
private struct PlanFormEnd: View {
    let model: PlanModel

    var body: some View {
        if let reasons = model.notSaved {
            FloodlitCard(title: PlanBuilderText.refusedTitle) {
                ForEach(reasons, id: \.self) { CheckInLine($0) }
                CheckInLine(PlanBuilderText.refusedHint)
            }
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(PlanID.refused)
        }
        if let error = model.error {
            Text(error)
                .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                .foregroundStyle(StrideTone.critical.textColor.color)
                .accessibilityIdentifier(PlanID.formError)
        }
        StrideButton(PlanBuilderText.create, isLoading: model.creating) { Task { await model.create() } }
            .disabled(model.isPreviewing || model.creating)
            .keyboardShortcut(.return, modifiers: .command)
            .accessibilityIdentifier(PlanID.create)
    }
}
