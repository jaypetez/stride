import Foundation
import Observation
import StrideEngine
import SwiftUI

/// Accessibility identifiers shared with the tests.
enum YouProfileID {
    static let raceDate = "profile.raceDate"
    static let pickRaceDate = "profile.raceDate.pick"
    static let useRaceDate = "profile.raceDate.use"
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
/// rebuilds every metric in the background, since the heart-rate anchors feed them all. The race goal has its own page
/// (`YouGoalScreen`) over the same model.
@MainActor
@Observable
final class YouProfileModel {
    var form = ProfileEntry()
    private(set) var errors: [ProfileError] = []
    private(set) var saveFailed = false
    private(set) var loaded = false
    let services: YouServices
    /// The race-goal distances the engine offers, in order.
    let raceDistances: [ProfileRaceDistance]

    /// The fields that take numbers: they keep only the digits the engine allows.
    private static let numberFields: [ProfileField] = [.birthYear, .maxHr, .restingHr, .thresholdHr]

    init(services: YouServices) {
        self.services = services
        raceDistances = services.engine.profileRaceDistances
    }

    /// The first start's form (IOS-135): what was typed so far, and no stored profile.
    convenience init(services: YouServices, form: ProfileEntry) {
        self.init(services: services)
        self.form = form
        loaded = true
    }

    /// Reads the profile. For the goal page (`forGoal`) a race that has been run is no goal any more: it starts without
    /// one, so the day it shows is the day it saves.
    func load(forGoal: Bool = false) {
        guard !loaded else { return }
        var base = services.syncPreferences.profile
        base.unitSystem = (services.units.units == .imperial ? ProfileUnits.imperial : .metric).rawValue
        form = (try? services.engine.profileEntry(stored: Self.stored(base))) ?? ProfileEntry()
        if forGoal, let date = form.raceDate, date < services.clock.today { selectRace(nil) }
        loaded = true
    }

    /// Today in the app's clock: the earliest race day.
    var today: Date { YouDays.date(services.clock.today) ?? services.clock.now }

    /// The race day for the date picker, which only shows once there is one.
    var raceDay: Date {
        get { form.raceDate.flatMap { YouDays.date($0) } ?? today }
        set { form.raceDate = YouDays.key(newValue) }
    }

    /// Picks a race distance, or none. A new goal has no day until the runner picks it: saving asks for it.
    func selectRace(_ key: String?) {
        form.raceDistance = key
        if key == nil { form.raceDate = nil }
    }

    /// The goal page cannot save because of a field that is on the profile form.
    var missesProfile: Bool { errors.contains { $0.field != .raceDate } }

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

    /// Checks the form without storing it and shows what is wrong.
    func validate() -> [ProfileError] {
        // The engine only throws on input it cannot read: the name's error keeps the form on screen.
        errors = (try? check().errors) ?? [ProfileError(field: .name, problem: .nameEmpty)]
        return errors
    }

    func clearErrors() {
        errors = []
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

    /// The form by the engine's rules. What it does not edit (the threshold pace, the VDOT) is taken from the profile as
    /// it is stored now: a sync may have worked it out since the form was opened.
    func check() throws -> ProfileCheck {
        try services.engine.checkProfile(
            form, today: services.clock.today, base: Self.stored(services.syncPreferences.profile))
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
    var body: some View {
        YouProfilePage(route: .profileEdit) { YouProfileForm(model: $0, onSave: $1) }
    }
}

/// The frame of the two pages that edit the profile: it reads the profile, and goes back once it is saved.
struct YouProfilePage<Content: View>: View {
    let route: Route
    @ViewBuilder let content: (YouProfileModel, @escaping () -> Void) -> Content

    @Environment(\.youServices) private var services
    @Environment(\.dismiss) private var dismiss
    @State private var model: YouProfileModel?

    var body: some View {
        Group {
            if let model, model.loaded {
                content(model) {
                    if model.save() { dismiss() }
                }
                .onChange(of: model.form) { model.changed() }
            } else {
                LoadingState()
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .background(FloodlitColors.background.color.ignoresSafeArea())
        .navigationTitle(route.title)
        .navigationBarTitleDisplayMode(.inline)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(route.screenID)
        .task {
            let model = model ?? YouProfileModel(services: services)
            model.load(forGoal: route == .goal)
            self.model = model
        }
    }
}

/// The form itself: what snapshots render. Who the runner is, then the heart rates Stride works from.
struct YouProfileForm: View {
    @Bindable var model: YouProfileModel
    let onSave: () -> Void

    var body: some View {
        FloodlitPage {
            YouAboutFields(model: model)
            YouHeartRateFields(model: model)
            YouProfileSave(model: model, note: YouProfileText.saveNote, onSave: onSave)
        }
    }
}

/// Who the runner is: name, birth year, sex and units. Also on the first start's profile step (IOS-135).
struct YouAboutFields: View {
    @Bindable var model: YouProfileModel

    var body: some View {
        Group {
            YouProfileField(
                label: YouProfileText.name, text: $model.form.name, error: model.error(.name),
                field: .name, numeric: false)
            YouProfileField(
                label: YouProfileText.birthYear, text: $model.form.birthYear, error: model.error(.birthYear),
                field: .birthYear, numeric: true)
            SectionHeader(YouProfileText.sex)
            ChoiceChips(
                ProfileSex.allCases.map {
                    SwitchSegment(value: $0, label: $0.label, id: "profile.sex.\($0.rawValue)")
                }, selected: model.form.sex, groupLabel: YouProfileText.sex, onTap: { model.form.sex = $0 })
            SectionHeader(YouText.units)
            ChoiceChips(
                ProfileUnits.allCases.map {
                    SwitchSegment(value: $0, label: $0.label, id: "profile.units.\($0.rawValue)")
                }, selected: model.form.unitSystem, groupLabel: YouText.units,
                onTap: { model.form.unitSystem = $0 })
        }
    }
}

/// The heart rates Stride works from, all optional.
struct YouHeartRateFields: View {
    @Bindable var model: YouProfileModel

    var body: some View {
        Group {
            SectionHeader(YouProfileText.heartRate)
            YouHint(text: YouProfileText.heartRateHint)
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

/// "Save", why it did not work, and what saving does.
struct YouProfileSave: View {
    let model: YouProfileModel
    let note: String
    let onSave: () -> Void

    var body: some View {
        if model.saveFailed {
            Text(YouProfileText.saveFailed)
                .font(StrideFont.body(TypeScale.medium))
                .foregroundStyle(StrideTone.critical.textColor.color)
        }
        StrideButton(YouProfileText.save, action: onSave)
            .accessibilityIdentifier(YouProfileID.save)
        YouHint(text: note)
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
                .foregroundStyle(FloodlitColors.text.color)
                .accessibilityHidden(true)
            TextField(label, text: $text)
                .font(StrideFont.body(TypeScale.medium))
                .foregroundStyle(FloodlitColors.text.color)
                .keyboardType(numeric ? .numberPad : .default)
                .textContentType(numeric ? nil : .name)
                .padding(.horizontal, Spacing.step4)
                .frame(minHeight: Spacing.step10)
                .overlay {
                    RoundedRectangle(cornerRadius: Radius.medium)
                        .strokeBorder(error == nil ? FloodlitColors.outline.color : StrideTone.critical.textColor.color)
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
            .foregroundStyle(StrideTone.critical.textColor.color)
            .accessibilityIdentifier(YouProfileID.error(field))
    }
}
