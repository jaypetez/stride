import StrideEngine
import SwiftUI

/// The controls of each part of "Change your plan" but the move (Android `TimeOffFields`, `DaysFields`, `RaceFields`,
/// `TuneUpFields`). What they show and allow is the engine's page.
@MainActor
struct PlanEditFields {
    let model: PlanEditModel
    let page: PlanEditPage
    let form: PlanEditForm
    let content: PlanEditContent

    private var unit: String { content.units == .imperial ? "mi" : "km" }

    // MARK: - Days off

    @ViewBuilder var timeOff: some View {
        PlanDateField(
            label: PlanEditText.firstDayOff, date: form.timeOffFrom, days: page.timeOffFrom,
            identifier: PlanEditID.offFrom
        ) { model.startTimeOff(on: $0) }
        PlanDateField(
            label: PlanEditText.lastDayOff, date: form.timeOffTo, days: page.timeOffTo, identifier: PlanEditID.offTo
        ) { day in model.edit { $0.timeOffTo = day } }
        CheckInLine(PlanEditText.daysOff(page.timeOffDays), isQuiet: true)
        previewButton(.timeOff, identifier: PlanEditID.offPreview)
    }

    // MARK: - Running days

    @ViewBuilder var days: some View {
        PlanFieldGroup(title: PlanEditText.runDays) {
            ChoiceChips(
                (page.minRunDays...page.maxRunDays).map {
                    SwitchSegment(
                        value: $0, label: String($0), spoken: PlanEditText.runDays($0), id: PlanEditID.runDays($0))
                }, selected: page.runDays, groupLabel: PlanEditText.runDays
            ) { count in model.edit { $0.runDays = count } }
        }
        PlanFieldGroup(title: PlanEditText.longRunDay) {
            ChoiceChips(
                weekdays(PlanEditID.longRunDay), selected: page.longRunDay, groupLabel: PlanEditText.longRunDay
            ) { day in model.edit { $0.longRunDay = day } }
        }
        PlanFieldGroup(title: PlanEditText.neverRun) {
            ChoiceChips(
                weekdays(PlanEditID.noRunDay), selected: Set(page.noRunDays), groupLabel: PlanEditText.neverRun
            ) { day in
                let picked = Set(page.noRunDays).symmetricDifference([day])
                model.edit { $0.noRunDays = picked.sorted() }
            }
        }
        previewButton(.days, identifier: PlanEditID.daysPreview, isEnabled: page.daysChanged)
    }

    private func weekdays(_ id: (Int) -> String) -> [SwitchSegment<Int>] {
        (1...7).map {
            SwitchSegment(
                value: $0, label: PlanDates.weekdayName(isoDay: $0), spoken: PlanDates.fullWeekdayName(isoDay: $0),
                id: id($0))
        }
    }

    // MARK: - The race

    @ViewBuilder var race: some View {
        PlanDateField(
            label: PlanEditText.raceDay, date: page.raceDate, days: page.raceDates, identifier: PlanEditID.raceDate
        ) { day in model.edit { $0.raceDate = day } }
        PlanFieldGroup(title: PlanEditText.distance) {
            ChoiceChips(
                distances(RaceDistance.allCases, PlanEditID.race), selected: page.distance,
                groupLabel: PlanEditText.distance
            ) { distance in model.edit { $0.distance = distance } }
        }
        if page.distance == .custom {
            PlanEditTextField(
                label: PlanEditText.distance(in: unit), value: page.customDistance, prompt: "",
                keyboard: .decimalPad, identifier: PlanEditID.customDistance
            ) { typed in model.edit { $0.customDistance = typed } }
        }
        PlanEditTextField(
            label: PlanEditText.goalTime, value: page.goalTime, prompt: PlanEditText.goalTimePrompt,
            keyboard: .numbersAndPunctuation, identifier: PlanEditID.goalTime, hint: PlanEditText.goalTimeHint
        ) { typed in model.edit { $0.goalTime = typed } }
        if let problem = model.problem {
            Text(PlanEditText.problem(problem, units: content.units))
                .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                .foregroundStyle(StrideTone.critical.textColor.color)
                .frame(maxWidth: .infinity, alignment: .leading)
                .ownHeight()
                .accessibilityIdentifier(PlanEditID.problem)
        }
        previewButton(.race, identifier: PlanEditID.racePreview, isEnabled: page.raceChanged)
    }

    private func distances(
        _ all: [RaceDistance], _ id: (RaceDistance) -> String
    ) -> [SwitchSegment<RaceDistance>] {
        all.map {
            SwitchSegment(
                value: $0, label: $0 == .custom ? PlanEditText.otherDistance : PlanText.distance($0), id: id($0))
        }
    }

    // MARK: - Races on the way

    @ViewBuilder var tuneUp: some View {
        ForEach(page.tuneUps, id: \.date) { race in
            PlanTuneUpRow(
                race: race, days: page.tuneUpDates,
                onMove: { day in Task { await model.moveTuneUp(from: race.date, to: day) } },
                onRemove: { Task { await model.removeTuneUp(on: race.date) } })
        }
        if let days = page.tuneUpDates {
            PlanDateField(
                label: PlanEditText.raceDay, date: form.tuneUpDate, days: days, identifier: PlanEditID.tuneUpDate
            ) { day in model.edit { $0.tuneUpDate = day } }
            PlanFieldGroup(title: PlanEditText.distance) {
                ChoiceChips(
                    distances(RaceDistance.allCases.filter { $0 != .custom }, PlanEditID.tuneUp),
                    selected: form.tuneUpDistance, groupLabel: PlanEditText.distance
                ) { distance in model.edit { $0.tuneUpDistance = distance } }
            }
            PlanEditTextField(
                label: PlanEditText.tuneUpName, value: form.tuneUpName, prompt: "", keyboard: .default,
                identifier: PlanEditID.tuneUpName
            ) { typed in model.edit { $0.tuneUpName = typed } }
            previewButton(.tuneUp, identifier: PlanEditID.tuneUpPreview, isEnabled: form.tuneUpDate != nil)
        } else {
            CheckInLine(PlanEditText.noTuneUpDay, isQuiet: true)
        }
    }

    private func previewButton(_ part: PlanEditPart, identifier: String, isEnabled: Bool = true) -> some View {
        StrideButton(PlanEditText.seeChanges) { Task { await model.preview(part) } }
            .disabled(!isEnabled || model.change.isChecking)
            .accessibilityIdentifier(identifier)
    }
}

/// A heading with its choices.
struct PlanFieldGroup<Content: View>: View {
    let title: String
    @ViewBuilder let content: Content

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
            CheckInLine(title, weight: .semiBold)
                .accessibilityAddTraits(.isHeader)
            content
        }
    }
}

/// A date with its label and the system's calendar, which offers only `days`. Without a date yet, a button that starts
/// on the first of them.
struct PlanDateField: View {
    let label: String
    /// YYYY-MM-DD.
    let date: String?
    let days: PlanEditPage.Days
    let identifier: String
    let onPick: (String) -> Void

    var body: some View {
        if let date {
            DatePicker(selection: binding(date), in: range(with: date), displayedComponents: .date) {
                CheckInLine(label)
            }
            .datePickerStyle(.compact)
            // The keys are days without a time: read and written in one zone.
            .environment(\.timeZone, .gmt)
            .frame(minHeight: Spacing.step10)
            .accessibilityIdentifier(identifier)
        } else {
            SideBySide(alignment: .center) {
                CheckInLine(label)
                StrideButton(PlanEditText.pickDay, icon: .brand(.calendar), kind: .tonal) { onPick(days.earliest) }
                    .accessibilityHint(label)
                    .accessibilityIdentifier(identifier)
            }
        }
    }

    private func binding(_ date: String) -> Binding<Date> {
        Binding(
            get: { PlanDates.date(fromKey: date) ?? .distantPast },
            set: { picked in
                let key = PlanDates.key(from: picked)
                if key != date { onPick(key) }
            })
    }

    /// What may be picked. The date on show is always in it, or the picker would show another one.
    private func range(with date: String) -> ClosedRange<Date> {
        let shown = PlanDates.date(fromKey: date) ?? .distantPast
        let first = min(PlanDates.date(fromKey: days.earliest) ?? .distantPast, shown)
        let last = max(days.latest.flatMap { PlanDates.date(fromKey: $0) } ?? .distantFuture, shown)
        return first...max(first, last)
    }
}

/// A labelled text field on a card. Its text is the engine's page until something is typed.
struct PlanEditTextField: View {
    let label: String
    let value: String
    let prompt: String
    let keyboard: UIKeyboardType
    let identifier: String
    var hint: String?
    let onType: (String) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
            CheckInLine(label, weight: .semiBold)
                .accessibilityHidden(true)
            TextField(
                label, text: Binding(get: { value }, set: { if $0 != value { onType($0) } }),
                prompt: Text(prompt).foregroundStyle(FloodlitColors.textMuted.color)
            )
            .font(StrideFont.body(TypeScale.medium))
            .foregroundStyle(FloodlitColors.text.color)
            .keyboardType(keyboard)
            .autocorrectionDisabled()
            .padding(.horizontal, FloodlitSpacing.large)
            .frame(minHeight: Spacing.step10)
            .background(FloodlitColors.control.color, in: RoundedRectangle(cornerRadius: FloodlitRadius.medium))
            .accessibilityLabel(label)
            .accessibilityHint(hint ?? "")
            .accessibilityIdentifier(identifier)
            if let hint {
                CheckInLine(hint, isQuiet: true)
                    .accessibilityHidden(true)
            }
        }
    }
}

/// A race on the way: move it to another day, or take it out. Either is shown first.
struct PlanTuneUpRow: View {
    let race: PlanEditPage.TuneUp
    /// Nil when it cannot move.
    let days: PlanEditPage.Days?
    let onMove: (String) -> Void
    let onRemove: () -> Void
    /// The day picked for it, before the change is looked at.
    @State private var picked: String?

    private var name: String {
        race.name.flatMap { $0.trimmingCharacters(in: .whitespaces).isEmpty ? nil : $0 } ?? race.distanceText
    }

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
            VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
                CheckInLine(name, weight: .semiBold)
                if name != race.distanceText { CheckInLine(race.distanceText, isQuiet: true) }
            }
            .accessibilityElement(children: .combine)
            if let days {
                PlanDateField(
                    label: PlanEditText.raceDay, date: picked ?? race.date, days: days,
                    identifier: PlanEditID.moveTuneUp(race.date)
                ) { picked = $0 }
                .accessibilityHint(PlanEditText.moveTuneUp(name))
                if let picked, picked != race.date {
                    StrideButton(PlanEditText.seeChanges, kind: .tonal) { onMove(picked) }
                        .accessibilityIdentifier(PlanEditID.previewTuneUpMove(race.date))
                }
            } else {
                CheckInLine(PlanDates.day(race.date), isQuiet: true)
            }
            StrideButton(PlanEditText.removeTuneUp(name), kind: .text, action: onRemove)
                .accessibilityIdentifier(PlanEditID.removeTuneUp(race.date))
        }
        .padding(FloodlitSpacing.medium)
        .frame(maxWidth: .infinity, alignment: .leading)
        .ownHeight()
        .background(FloodlitColors.control.color, in: RoundedRectangle(cornerRadius: FloodlitRadius.large))
    }
}
