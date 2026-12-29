import StrideEngine
import SwiftUI

/// What the runner trains for: a race distance, any other distance, or no race.
struct PlanGoalCard: View {
    let model: PlanModel
    let units: Units

    var body: some View {
        FloodlitCard(title: PlanBuilderText.goalQuestion) {
            ChoiceChips(choices, selected: selected, groupLabel: PlanBuilderText.goalQuestion) { distance in
                if let distance { model.setDistance(distance) } else { model.setKind(.build) }
            }
            if model.form.kind == .race && model.form.distance == .custom {
                PlanFormField(
                    label: PlanText.customDistanceLabel(units == .imperial ? "mi" : "km"),
                    text: Binding(
                        get: { model.form.customDistance }, set: { model.edit(\.customDistance, $0) }),
                    prompt: "15", keyboard: .decimalPad, identifier: PlanID.customDistance)
            }
        }
    }

    /// "No race" is nil.
    private var choices: [SwitchSegment<RaceDistance?>] {
        let races = RaceDistance.allCases.map { distance in
            SwitchSegment<RaceDistance?>(
                value: distance,
                label: distance == .custom ? PlanBuilderText.other : PlanText.distance(distance),
                id: PlanID.goal(distance))
        }
        return races + [SwitchSegment(value: nil, label: PlanBuilderText.noRace, id: PlanID.noRace)]
    }

    private var selected: Set<RaceDistance?> {
        [model.form.kind == .build ? nil : model.form.distance]
    }
}

/// The race day, the goal time, and what the engine thinks of that time.
struct PlanRaceCard: View {
    let model: PlanModel
    /// YYYY-MM-DD.
    let earliest: String

    var body: some View {
        FloodlitCard(title: PlanBuilderText.raceQuestion) {
            DateRow {
                DatePicker(
                    PlanBuilderText.raceDay, selection: raceDay, in: earliestDay..., displayedComponents: .date
                )
                .environment(\.timeZone, .gmt)
                .tint(FloodlitColors.action.color)
                .accessibilityIdentifier(PlanID.raceDate)
            } label: {
                CheckInLine(PlanBuilderText.raceDay)
            }
            PlanFormField(
                label: PlanBuilderText.goalTime,
                text: Binding(get: { model.form.goalTime }, set: { model.edit(\.goalTime, $0) }),
                prompt: PlanBuilderText.goalTimePlaceholder, keyboard: .numbersAndPunctuation,
                identifier: PlanID.goalTime)
            if let goal = model.preview?.goal {
                check(goal)
            } else {
                CheckInLine(PlanBuilderText.goalTimeHint, isQuiet: true)
            }
        }
    }

    private func check(_ goal: GoalTimeCheck) -> some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
            CheckInLine(goal.ratingText, weight: .semiBold)
            CheckInLine(goal.summary)
            if let gap = goal.gapText { CheckInLine(gap, isQuiet: true) }
        }
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier(PlanID.goalCheck)
    }

    private var earliestDay: Date { PlanDates.date(fromKey: earliest) ?? .distantPast }

    private var raceDay: Binding<Date> {
        Binding(
            get: { PlanDates.date(fromKey: model.form.raceDate) ?? earliestDay },
            set: { model.edit(\.raceDate, PlanDates.key(from: $0)) })
    }
}

/// The length of a plan without a race (MVP-026).
struct PlanLengthCard: View {
    let model: PlanModel
    let defaults: PlanFormDefaults

    var body: some View {
        FloodlitCard(title: PlanBuilderText.length, subtitle: PlanBuilderText.lengthHint) {
            Stepper(
                value: Binding(get: { model.form.buildWeeks }, set: { model.setBuildWeeks($0) }),
                in: defaults.minBuildWeeks...defaults.maxBuildWeeks
            ) {
                CheckInLine(PlanBuilderText.weeks(model.form.buildWeeks), weight: .semiBold)
            }
            .frame(minHeight: Spacing.step10)
            .accessibilityIdentifier(PlanID.buildWeeks)
        }
    }
}

/// When the runner can run (PLAN-050), and the recent running the plan starts from (MVP-025).
struct PlanRunDaysCard: View {
    let model: PlanModel
    let snapshot: PlanSnapshot

    var body: some View {
        FloodlitCard(title: PlanBuilderText.weekQuestion, subtitle: seed) {
            CheckInLine(PlanBuilderText.runDays, weight: .semiBold)
                .accessibilityHidden(true)
            ChoiceChips(runDays, selected: [model.form.runDays], groupLabel: PlanBuilderText.runDays) {
                model.setRunDays($0)
            }
            CheckInLine(PlanBuilderText.longRunDay, weight: .semiBold)
                .accessibilityHidden(true)
            ChoiceChips(days, selected: [model.form.longRunDay], groupLabel: PlanBuilderText.longRunDay) {
                model.setLongRunDay($0)
            }
            CheckInLine(PlanBuilderText.availabilityHint, isQuiet: true)
        }
    }

    private var seed: String {
        snapshot.seed.map { PlanBuilderText.seed(hours: $0.weeklyHoursText, longest: $0.longestRunMinText) }
            ?? PlanBuilderText.noSeed
    }

    private var runDays: [SwitchSegment<Int>] {
        (snapshot.defaults.minRunDays...snapshot.defaults.maxRunDays).map {
            SwitchSegment(
                value: $0, label: String($0), spoken: PlanBuilderText.runDaysValue($0), id: PlanID.runDays($0))
        }
    }

    private var days: [SwitchSegment<Int>] {
        (1...7).map {
            SwitchSegment(
                value: $0, label: PlanDates.weekdayName(isoDay: $0), spoken: PlanDates.fullWeekdayName(isoDay: $0),
                id: PlanID.longRunDay($0))
        }
    }
}

/// The switch for longer marathon long runs (#1219), after the choices that decide whether they fit. It stays off, and
/// says why, when they do not.
struct PlanLongRunsCard: View {
    let model: PlanModel
    let longRuns: LongRunSwitch

    var body: some View {
        FloodlitCard {
            Toggle(
                isOn: Binding(
                    get: { longRuns.available && model.form.extraLongRuns }, set: { model.setExtraLongRuns($0) })
            ) {
                CheckInLine(longRuns.title, weight: .semiBold)
            }
            .tint(FloodlitColors.action.color)
            .disabled(!model.canTurnLongRuns)
            .frame(minHeight: Spacing.step10)
            .accessibilityHint(longRuns.detail)
            .accessibilityIdentifier(PlanID.longRuns)
            // Outside the switch: a switch that is off for a reason is drawn faint, and the reason must not be.
            CheckInLine(longRuns.detail)
                .accessibilityIdentifier(PlanID.longRunsDetail)
            CheckInLine(longRuns.needs, isQuiet: true)
        }
    }
}

/// A labelled text field of the form, at least 44 points tall.
struct PlanFormField: View {
    let label: String
    @Binding var text: String
    let prompt: String
    let keyboard: UIKeyboardType
    let identifier: String

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
            CheckInLine(label, weight: .semiBold)
                .accessibilityHidden(true)
            TextField(label, text: $text, prompt: Text(prompt).foregroundStyle(FloodlitColors.textMuted.color))
                .font(StrideFont.body(TypeScale.medium))
                .foregroundStyle(FloodlitColors.text.color)
                .keyboardType(keyboard)
                .autocorrectionDisabled()
                .submitLabel(.done)
                .padding(.horizontal, FloodlitSpacing.large)
                .frame(minHeight: Spacing.step10)
                .background(FloodlitColors.control.color, in: RoundedRectangle(cornerRadius: FloodlitRadius.medium))
                .accessibilityLabel(label)
                .accessibilityIdentifier(identifier)
        }
    }
}
