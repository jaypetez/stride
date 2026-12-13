import Foundation
import Observation
import StrideEngine
import SwiftUI

/// Accessibility identifiers shared with the tests.
enum YouProfileID {
    static let raceDate = "profile.raceDate"
    static let save = "profile.save"

    /// A text field: `profile.name`, `profile.birthYear`, `profile.maxHr`...
    static func field(_ field: String) -> String { "profile.\(field)" }
    static func error(_ field: String) -> String { "profile.error.\(field)" }
}

/// You → Edit profile (IOS-050, Android `ProfileEditViewModel`): the form as typed, checked by the engine's rules
/// (`ProfileRules`, the same as Android's). Saving stores the profile and the units, then rebuilds every metric in the
/// background, since the heart-rate anchors feed them all.
@MainActor
@Observable
final class YouProfileModel {
    var form = ProfileFormFields()
    private(set) var errors: [ProfileFieldError] = []
    private(set) var saveFailed = false
    private(set) var loaded = false
    private var base = RunnerProfile()
    let services: YouServices

    init(services: YouServices) {
        self.services = services
    }

    func load() {
        guard !loaded else { return }
        base = services.syncPreferences.profile
        base.unitSystem = services.units.units == .imperial ? "IMPERIAL" : "METRIC"
        form = (try? services.engine.profileForm(base)) ?? ProfileFormFields()
        loaded = true
    }

    /// Today in the app's clock: the earliest race day.
    var today: Date { YouDays.date(services.clock.today) ?? services.clock.now }

    /// The race day for the date picker; unset reads as today.
    var raceDay: Date {
        get { form.raceDate.flatMap(YouDays.date) ?? today }
        set { form.raceDate = YouDays.key(newValue) }
    }

    /// Picks a race distance (or none); a new goal starts on today until the user picks its day.
    func selectRace(_ key: String?) {
        form.raceDistance = key
        if key == nil {
            form.raceDate = nil
        } else if form.raceDate == nil {
            form.raceDate = services.clock.today
        }
    }

    /// The error shown under `field`, if any.
    func error(_ field: String) -> String? {
        errors.first { $0.field == field }.map(YouProfileText.error)
    }

    /// Re-checks while errors show, so each clears as soon as it is fixed (Android `onChange`).
    func changed() {
        guard !errors.isEmpty else { return }
        errors = (try? check().errors) ?? errors
    }

    /// Checks and stores the profile; true when it was saved.
    func save() -> Bool {
        saveFailed = false
        guard let result = try? check() else {
            saveFailed = true
            return false
        }
        errors = result.errors
        guard let profile = result.profile else { return false }
        services.syncPreferences.profile = profile
        services.units.units = profile.unitSystem == "IMPERIAL" ? .imperial : .metric
        let services = services
        Task.detached(priority: .utility) { YouProfileRecompute.run(services) }
        return true
    }

    private func check() throws -> ProfileCheck {
        try services.engine.checkProfile(form, today: services.clock.today, base: base)
    }
}

/// Rebuilds every metric with the new heart-rate anchors after a profile save (Android `ProfileEditViewModel`).
enum YouProfileRecompute {
    /// Off the main actor. A sync that holds the lock recomputes anyway, so this one is skipped.
    static func run(_ services: YouServices) {
        guard let store = services.holder?.current, services.lock.tryAcquire() else { return }
        defer { services.lock.release() }
        try? MetricsRecomputer(store: store, preferences: services.syncPreferences, clock: services.clock)
            .recompute(changed: nil, from: nil)
    }
}

/// The profile form screen.
struct YouProfileEditScreen: View {
    @Environment(\.youServices) private var services
    @Environment(\.dismiss) private var dismiss
    @State private var model: YouProfileModel?

    var body: some View {
        Group {
            if let model, model.loaded {
                YouProfileForm(model: model) {
                    if model.save() { dismiss() }
                }
            } else {
                ProgressView()
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .background(BrandColors.background.color.ignoresSafeArea())
        .navigationTitle(Route.profileEdit.title)
        .navigationBarTitleDisplayMode(.inline)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(Route.profileEdit.screenID)
        .task {
            let model = model ?? YouProfileModel(services: services)
            model.load()
            self.model = model
        }
    }
}

/// The form itself: what snapshots render.
struct YouProfileForm: View {
    @Bindable var model: YouProfileModel
    let onSave: () -> Void

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Spacing.step5) {
                YouProfileField(
                    label: YouProfileText.name, text: $model.form.name, error: model.error("name"),
                    field: "name", numeric: false)
                YouProfileField(
                    label: YouProfileText.birthYear, text: $model.form.birthYear, error: model.error("birthYear"),
                    field: "birthYear", numeric: true)
                YouChoiceChips(
                    title: YouProfileText.sex, choices: YouProfileText.sexes, selected: model.form.sex,
                    label: YouProfileText.sexLabel, identifier: { "profile.sex.\($0)" },
                    onSelect: { model.form.sex = $0 })
                YouChoiceChips(
                    title: YouText.units, choices: ["METRIC", "IMPERIAL"], selected: model.form.unitSystem,
                    label: { $0 == "IMPERIAL" ? YouText.miles : YouText.kilometres },
                    identifier: { "profile.units.\($0)" }, onSelect: { model.form.unitSystem = $0 })
                heartRate
                YouProfileRaceGoal(model: model)
                if model.saveFailed {
                    Text(YouProfileText.saveFailed)
                        .font(StrideFont.body(TypeScale.medium))
                        .foregroundStyle(BrandColors.dangerText.color)
                }
                Text(YouProfileText.saveNote)
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(BrandColors.textMuted.color)
                Button(YouProfileText.save, action: onSave)
                    .buttonStyle(.stridePrimary)
                    .frame(maxWidth: .infinity)
                    .accessibilityIdentifier(YouProfileID.save)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(Spacing.step5)
        }
        .onChange(of: model.form) { model.changed() }
    }

    private var heartRate: some View {
        VStack(alignment: .leading, spacing: Spacing.step4) {
            YouSectionHeader(title: YouProfileText.heartRate)
            Text(YouProfileText.heartRateHint)
                .font(StrideFont.body(TypeScale.small))
                .foregroundStyle(BrandColors.textMuted.color)
            YouProfileField(
                label: YouProfileText.maxHr, text: $model.form.maxHr, error: model.error("maxHr"),
                field: "maxHr", numeric: true)
            YouProfileField(
                label: YouProfileText.restingHr, text: $model.form.restingHr, error: model.error("restingHr"),
                field: "restingHr", numeric: true)
            YouProfileField(
                label: YouProfileText.thresholdHr, text: $model.form.thresholdHr, error: model.error("thresholdHr"),
                field: "thresholdHr", numeric: true)
        }
    }
}

/// The optional race goal: a distance, then its day.
struct YouProfileRaceGoal: View {
    @Bindable var model: YouProfileModel

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step4) {
            YouSectionHeader(title: YouProfileText.raceGoal)
            YouChoiceChips(
                title: YouProfileText.raceGoal, choices: choices, selected: model.form.raceDistance,
                label: YouProfileText.raceLabel, identifier: { "profile.race.\($0 ?? "none")" },
                onSelect: { model.selectRace($0) })
            if model.form.raceDistance != nil {
                datePicker
                    .font(StrideFont.body(TypeScale.medium))
                    .foregroundStyle(BrandColors.text.color)
                    .frame(minHeight: Spacing.step10)
                    .accessibilityIdentifier(YouProfileID.raceDate)
                if let error = model.error("raceDate") {
                    YouProfileError(text: error, field: "raceDate")
                }
            }
        }
    }

    private var datePicker: some View {
        DatePicker(YouProfileText.raceDay, selection: $model.raceDay, in: model.today..., displayedComponents: .date)
    }

    /// No goal, then the engine's race distances.
    private var choices: [String?] {
        let keys: [String?] = model.services.engine.profileRaceDistances
        return [nil] + keys
    }
}

/// `yyyy-MM-dd` day keys and the date pickers' dates, in the phone's calendar.
enum YouDays {
    static func date(_ key: String) -> Date? {
        let parts = key.split(separator: "-").compactMap { Int($0) }
        guard parts.count == 3 else { return nil }
        return Calendar.current.date(from: DateComponents(year: parts[0], month: parts[1], day: parts[2]))
    }

    static func key(_ date: Date) -> String {
        StoreDates.day(of: date, in: Calendar.current.timeZone)
    }
}

/// One text field with its label and error, at least 44 pt tall.
struct YouProfileField: View {
    let label: String
    @Binding var text: String
    let error: String?
    /// The engine's field name: `name`, `birthYear`, `maxHr`, `restingHr` or `thresholdHr`.
    let field: String
    let numeric: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step2) {
            Text(label)
                .font(StrideFont.body(TypeScale.small, weight: .semiBold))
                .foregroundStyle(BrandColors.text.color)
                .accessibilityHidden(true)
            TextField(label, text: $text)
                .font(StrideFont.body(TypeScale.medium))
                .foregroundStyle(BrandColors.text.color)
                .keyboardType(numeric ? .numberPad : .default)
                .textContentType(numeric ? nil : .name)
                .padding(.horizontal, Spacing.step4)
                .frame(minHeight: Spacing.step10)
                .overlay {
                    RoundedRectangle(cornerRadius: Radius.medium)
                        .strokeBorder(error == nil ? BrandColors.border.color : BrandColors.dangerText.color)
                }
                .accessibilityLabel(label)
                .accessibilityIdentifier(YouProfileID.field(field))
            if let error {
                YouProfileError(text: error, field: field)
            }
        }
    }
}

/// A field's error, in the danger colour.
struct YouProfileError: View {
    let text: String
    let field: String

    var body: some View {
        Text(text)
            .font(StrideFont.body(TypeScale.small))
            .foregroundStyle(BrandColors.dangerText.color)
            .accessibilityIdentifier(YouProfileID.error(field))
    }
}
