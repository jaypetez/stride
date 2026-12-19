import Foundation
import Observation
import StrideEngine
import SwiftUI

/// Accessibility identifiers shared with the tests.
enum YouProfileID {
    static let raceDate = "profile.raceDate"
    static let save = "profile.save"

    /// A text field: `profile.name`, `profile.birthYear`, `profile.maxHr`...
    static func field(_ field: ProfileField) -> String { "profile.\(name(field))" }
    static func error(_ field: ProfileField) -> String { "profile.error.\(name(field))" }

    private static func name(_ field: ProfileField) -> String {
        switch field {
        case .name: "name"
        case .birthYear: "birthYear"
        case .maxHr: "maxHr"
        case .restingHr: "restingHr"
        case .thresholdHr: "thresholdHr"
        case .raceDate: "raceDate"
        }
    }
}

/// You → Edit profile (IOS-050, Android `ProfileEditViewModel`): the form as typed, checked by the engine's rules
/// (core:shared `ProfileRules`, the same as Android's and onboarding's). Saving stores the profile and the units, then
/// rebuilds every metric in the background, since the heart-rate anchors feed them all.
@MainActor
@Observable
final class YouProfileModel {
    var form = ProfileEntry()
    private(set) var errors: [ProfileError] = []
    private(set) var saveFailed = false
    private(set) var loaded = false
    private var base = RunnerProfile()
    let services: YouServices
    /// The race-goal distances the engine offers, in order.
    let raceDistances: [ProfileRaceDistance]

    /// The fields that take numbers: they keep only the digits the engine allows.
    private static let numberFields: [ProfileField] = [.birthYear, .maxHr, .restingHr, .thresholdHr]

    init(services: YouServices) {
        self.services = services
        raceDistances = services.engine.profileRaceDistances
    }

    func load() {
        guard !loaded else { return }
        base = services.syncPreferences.profile
        base.unitSystem = (services.units.units == .imperial ? ProfileUnits.imperial : .metric).rawValue
        form = (try? services.engine.profileEntry(stored: Self.stored(base))) ?? ProfileEntry()
        loaded = true
    }

    /// Today in the app's clock: the earliest race day.
    var today: Date { YouDays.date(services.clock.today) ?? services.clock.now }

    /// The race day for the date picker; unset reads as today.
    var raceDay: Date {
        get { form.raceDate.flatMap { YouDays.date($0) } ?? today }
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

    /// The error shown under `field`, if any, in onboarding's words.
    func error(_ field: ProfileField) -> String? {
        errors.first { $0.field == field }?.message
    }

    /// Keeps number fields to the engine's digits, then re-checks while errors show, so each clears as soon as it is
    /// fixed (Android `onChange`).
    func changed() {
        for field in Self.numberFields {
            let kept = services.engine.profileDigits(form[field], field: field)
            if kept != form[field] {
                form[field] = kept
            }
        }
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
        guard result.isValid else { return false }
        guard
            let json = result.profileJSON,
            let profile = try? JSONDecoder().decode(RunnerProfile.self, from: Data(json.utf8))
        else {
            saveFailed = true
            return false
        }
        services.syncPreferences.profile = profile
        services.units.units = profile.unitSystem == ProfileUnits.imperial.rawValue ? .imperial : .metric
        let services = services
        Task.detached(priority: .utility) { YouProfileRecompute.run(services) }
        return true
    }

    private func check() throws -> ProfileCheck {
        try services.engine.checkProfile(form, today: services.clock.today, base: Self.stored(base))
    }

    /// The profile in the stored format the engine reads (Android's `AthleteProfile` JSON).
    private static func stored(_ profile: RunnerProfile) throws -> String {
        guard let json = String(bytes: try JSONEncoder().encode(profile), encoding: .utf8) else {
            throw CocoaError(.coderInvalidValue)
        }
        return json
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
                    label: YouProfileText.name, text: $model.form.name, error: model.error(.name),
                    field: .name, numeric: false)
                YouProfileField(
                    label: YouProfileText.birthYear, text: $model.form.birthYear, error: model.error(.birthYear),
                    field: .birthYear, numeric: true)
                YouChoiceChips(
                    title: YouProfileText.sex, choices: ProfileSex.allCases, selected: model.form.sex,
                    label: { $0.label }, identifier: { "profile.sex.\($0.rawValue)" },
                    onSelect: { model.form.sex = $0 })
                YouChoiceChips(
                    title: YouText.units, choices: ProfileUnits.allCases, selected: model.form.unitSystem,
                    label: { $0.label }, identifier: { "profile.units.\($0.rawValue)" },
                    onSelect: { model.form.unitSystem = $0 })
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
                label: YouProfileText.maxHr, text: $model.form.maxHr, error: model.error(.maxHr),
                field: .maxHr, numeric: true)
            YouProfileField(
                label: YouProfileText.restingHr, text: $model.form.restingHr, error: model.error(.restingHr),
                field: .restingHr, numeric: true)
            YouProfileField(
                label: YouProfileText.thresholdHr, text: $model.form.thresholdHr,
                error: model.error(.thresholdHr), field: .thresholdHr, numeric: true)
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
                label: { $0.map(RaceLabel.text(for:)) ?? YouProfileText.raceNone },
                identifier: { "profile.race.\($0 ?? "none")" },
                onSelect: { model.selectRace($0) })
            if model.form.raceDistance != nil {
                datePicker
                    .font(StrideFont.body(TypeScale.medium))
                    .foregroundStyle(BrandColors.text.color)
                    .frame(minHeight: Spacing.step10)
                    .accessibilityIdentifier(YouProfileID.raceDate)
                if let error = model.error(.raceDate) {
                    YouProfileError(text: error, field: .raceDate)
                }
            }
        }
    }

    private var datePicker: some View {
        DatePicker(YouProfileText.raceDay, selection: $model.raceDay, in: model.today..., displayedComponents: .date)
    }

    /// No goal, then the engine's race distances.
    private var choices: [String?] {
        let keys: [String] = model.raceDistances.map(\.key)
        return [nil] + keys
    }
}

/// `yyyy-MM-dd` day keys and the date pickers' dates, in the phone's time zone. The keys are Gregorian whatever the
/// phone's calendar is (a Buddhist or Japanese calendar would read 2026 as another year), so they are read with a
/// Gregorian calendar; `calendar` only lends its time zone.
enum YouDays {
    static func date(_ key: String, calendar: Calendar = .current) -> Date? {
        let parts = key.split(separator: "-").compactMap { Int($0) }
        guard parts.count == 3 else { return nil }
        var gregorian = Calendar(identifier: .gregorian)
        gregorian.timeZone = calendar.timeZone
        return gregorian.date(from: DateComponents(year: parts[0], month: parts[1], day: parts[2]))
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
    let field: ProfileField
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
    let field: ProfileField

    var body: some View {
        Text(text)
            .font(StrideFont.body(TypeScale.small))
            .foregroundStyle(BrandColors.dangerText.color)
            .accessibilityIdentifier(YouProfileID.error(field))
    }
}
