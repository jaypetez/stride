import StrideEngine
import SwiftUI

/// The time-trial form (IOS-127, Android `TrialContent`): the distance, the time, the day and, when it was warm or cold,
/// the temperature. The engine checks it; what it refuses is said above the Save button.
struct TimeTrialSheet: View {
    let form: TimeTrialForm
    /// YYYY-MM-DD; a time trial is never in the future.
    let today: String
    let units: Units
    let model: PlanModel

    private var engine: StrideEngine { model.engine }
    private var distances: [TimeTrialDistance] { (try? engine.timeTrialDistances()) ?? [] }

    var body: some View {
        NavigationStack {
            FloodlitPage {
                VStack(alignment: .leading, spacing: FloodlitSpacing.section) {
                    CheckInLine(PlanPacesText.formText)
                    distance
                    field(
                        PlanPacesText.yourTime, text: binding(\.time), prompt: PlanPacesText.timePrompt,
                        keyboard: .numbersAndPunctuation, identifier: PlanPacesID.time)
                    DatePicker(selection: date, in: ...latest, displayedComponents: .date) {
                        CheckInLine(PlanPacesText.date)
                    }
                    .datePickerStyle(.compact)
                    .environment(\.timeZone, .gmt)
                    .frame(minHeight: Spacing.step10)
                    .accessibilityIdentifier(PlanPacesID.date)
                    temperature
                    if let error = form.error {
                        NoticeCard(
                            title: PlanPacesText.notSaved, text: error, icon: .system("exclamationmark.triangle"),
                            tone: .critical
                        )
                        .accessibilityElement(children: .combine)
                        .accessibilityIdentifier(PlanPacesID.error)
                    }
                    StrideButton(PlanPacesText.save, isLoading: form.isSaving) {
                        Task { await model.saveTrial() }
                    }
                    .accessibilityIdentifier(PlanPacesID.save)
                }
            }
            .background(FloodlitColors.background.color.ignoresSafeArea())
            .navigationTitle(form.draft.editing == nil ? PlanPacesText.add : PlanPacesText.change)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(PlanPacesText.close) { model.closeTrial() }
                        .accessibilityIdentifier(PlanPacesID.close)
                }
            }
        }
        .accessibilityIdentifier(PlanPacesID.sheet)
    }

    private var distance: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
            CheckInLine(PlanPacesText.distance, weight: .semiBold)
                .accessibilityAddTraits(.isHeader)
            ChoiceChips(
                distances.map {
                    SwitchSegment(value: $0.distanceM, label: $0.text, id: PlanPacesID.choice($0.distanceM))
                } + [SwitchSegment(value: Self.other, label: PlanPacesText.other, id: PlanPacesID.choice(nil))],
                selected: form.draft.distanceM ?? Self.other, groupLabel: PlanPacesText.distance
            ) { value in model.editTrial { $0.distanceM = value == Self.other ? nil : value } }
            if let usual = distances.first(where: { $0.distanceM == form.draft.distanceM }) {
                CheckInLine(PlanPacesText.laps(usual.laps), isQuiet: true)
            } else {
                field(
                    PlanText.customDistanceLabel(units == .imperial ? "mi" : "km"), text: binding(\.customDistance),
                    prompt: "", keyboard: .decimalPad, identifier: PlanPacesID.distance)
            }
        }
    }

    /// Stands for a typed distance among the chips.
    private static let other = 0.0

    @ViewBuilder private var temperature: some View {
        let degrees = engine.timeTrialTemperatures()
        if let celsius = form.draft.tempC {
            DegreeStepper(
                title: PlanPacesText.temperature, value: engine.temperatureText(celsius: celsius, units: units),
                less: PlanPacesText.cooler, more: PlanPacesText.warmer,
                onLess: celsius > degrees.range.lowerBound ? { model.editTrial { $0.tempC = celsius - 1 } } : nil,
                onMore: celsius < degrees.range.upperBound ? { model.editTrial { $0.tempC = celsius + 1 } } : nil)
        } else {
            StrideButton(PlanPacesText.addTemperature, kind: .text) { model.editTrial { $0.tempC = degrees.start } }
                .accessibilityIdentifier(PlanPacesID.temperature)
        }
    }

    private func field(
        _ label: String, text: Binding<String>, prompt: String, keyboard: UIKeyboardType, identifier: String
    ) -> some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
            CheckInLine(label, weight: .semiBold)
                .accessibilityHidden(true)
            TextField(label, text: text, prompt: Text(prompt).foregroundStyle(FloodlitColors.textMuted.color))
                .font(StrideFont.body(TypeScale.medium))
                .foregroundStyle(FloodlitColors.text.color)
                .keyboardType(keyboard)
                .autocorrectionDisabled()
                .padding(.horizontal, FloodlitSpacing.large)
                .frame(minHeight: Spacing.step10)
                .background(FloodlitColors.control.color, in: RoundedRectangle(cornerRadius: FloodlitRadius.medium))
                .accessibilityLabel(label)
                .accessibilityIdentifier(identifier)
        }
    }

    private func binding(_ path: WritableKeyPath<TimeTrialDraft, String> & Sendable) -> Binding<String> {
        // Read from the model and not from `form`, which is as old as the last time the sheet was drawn: a field that is
        // set back to it while someone types fast loses what was typed since.
        Binding(
            get: { (model.pacing.form ?? form).draft[keyPath: path] },
            set: { value in model.editTrial { $0[keyPath: path] = value } })
    }

    private var latest: Date { PlanDates.date(fromKey: today) ?? .distantFuture }

    private var date: Binding<Date> {
        Binding(
            get: { PlanDates.date(fromKey: form.draft.date) ?? latest },
            set: { day in model.editTrial { $0.date = PlanDates.key(from: day) } })
    }
}
