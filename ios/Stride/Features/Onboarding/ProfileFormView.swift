import StrideEngine
import SwiftUI

/// The profile step's form (Android `ProfileForm`): name, birth year, sex, units, the optional heart rates and the
/// optional race goal. Numbers stay the text the user typed; the engine checks them when Continue is pressed.
struct ProfileFormView: View {
    @Bindable var model: OnboardingModel

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step5) {
            field(String(localized: "Name"), field: .name, id: OnboardingID.name)
                .textContentType(.name)
                .textInputAutocapitalization(.words)
            field(String(localized: "Birth year"), field: .birthYear, id: OnboardingID.birthYear)
            sexChoice
            unitsChoice
            SectionLabel(title: String(localized: "Heart rate (optional)"))
            Text("Leave blank and Stride estimates these from your runs.")
                .font(StrideFont.body(TypeScale.small))
                .foregroundStyle(BrandColors.textMuted.color)
            field(String(localized: "Max HR (bpm)"), field: .maxHr)
            field(String(localized: "Resting HR (bpm)"), field: .restingHr)
            field(String(localized: "Threshold HR (bpm)"), field: .thresholdHr)
            RaceGoalView(model: model)
        }
    }

    private var sexChoice: some View {
        VStack(alignment: .leading, spacing: Spacing.step3) {
            SectionLabel(title: String(localized: "Sex"))
            ChoiceRow {
                ForEach(ProfileSex.allCases, id: \.self) { sex in
                    ChoiceChip(label: sex.label, isSelected: model.profile.sex == sex) {
                        model.profile.sex = sex
                    }
                }
            }
        }
    }

    private var unitsChoice: some View {
        VStack(alignment: .leading, spacing: Spacing.step3) {
            SectionLabel(title: String(localized: "Units"))
            ChoiceRow {
                ForEach(ProfileUnits.allCases, id: \.self) { units in
                    ChoiceChip(label: units.label, isSelected: model.profile.unitSystem == units) {
                        model.profile.unitSystem = units
                    }
                }
            }
        }
    }

    /// A field bound to the entry; number fields keep only the digits the engine allows.
    private func field(_ label: String, field: ProfileField, id: String? = nil) -> some View {
        let isNumber = field != .name
        let error = model.error(for: field)?.message
        return LabeledField(label: label, text: $model.profile[field], error: error, id: id)
            .keyboardType(isNumber ? .numberPad : .default)
            .onChange(of: model.profile[field]) { _, typed in
                guard isNumber else { return }
                let kept = model.digits(typed, for: field)
                if kept != typed {
                    model.profile[field] = kept
                }
            }
    }
}

/// A text field with its label above and its error below. The error is also the field's VoiceOver hint.
private struct LabeledField: View {
    let label: String
    @Binding var text: String
    let error: String?
    let id: String?

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step2) {
            Text(label)
                .font(StrideFont.body(TypeScale.small, weight: .semiBold))
                .foregroundStyle(BrandColors.text.color)
                .accessibilityHidden(true)
            TextField(label, text: $text)
                .font(StrideFont.body(TypeScale.medium))
                .foregroundStyle(BrandColors.text.color)
                .padding(.horizontal, Spacing.step4)
                .frame(minHeight: Spacing.step10)
                .background(BrandColors.surface.color, in: RoundedRectangle(cornerRadius: Radius.medium))
                .overlay {
                    RoundedRectangle(cornerRadius: Radius.medium)
                        .strokeBorder((error == nil ? BrandColors.border : BrandColors.dangerText).color, lineWidth: 1)
                }
                .accessibilityLabel(label)
                .accessibilityHint(error ?? "")
                .accessibilityIdentifier(id ?? label)
            if let error {
                FieldError(message: error)
            }
        }
    }
}

/// The optional race goal: no goal or one of the engine's distances, then its date.
private struct RaceGoalView: View {
    @Bindable var model: OnboardingModel

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step3) {
            SectionLabel(title: String(localized: "Race goal (optional)"))
            ChoiceRow {
                ChoiceChip(label: String(localized: "None"), isSelected: model.profile.raceDistance == nil) {
                    model.setRaceDistance(nil)
                }
                ForEach(model.raceDistances) { distance in
                    ChoiceChip(
                        label: RaceLabel.text(for: distance.key),
                        isSelected: model.profile.raceDistance == distance.key
                    ) {
                        model.setRaceDistance(distance.key)
                    }
                }
            }
            if model.profile.raceDistance != nil {
                raceDate
                if let error = model.error(for: .raceDate) {
                    FieldError(message: error.message)
                }
            }
        }
    }

    @ViewBuilder private var raceDate: some View {
        if model.profile.raceDate == nil {
            Button(String(localized: "Pick race date")) { model.raceDay = model.earliestRaceDay }
                .buttonStyle(.strideOutlined)
        } else {
            DatePicker(
                String(localized: "Race day"),
                selection: $model.raceDay,
                in: model.earliestRaceDay...,
                displayedComponents: .date
            )
            .font(StrideFont.body(TypeScale.medium))
            .foregroundStyle(BrandColors.text.color)
            .environment(\.timeZone, model.zone)
        }
    }
}

/// The race-goal labels (Android's `race_*` strings), by the engine's distance key.
enum RaceLabel {
    static func text(for key: String) -> String {
        switch key {
        case "5k": String(localized: "5K")
        case "10k": String(localized: "10K")
        case "half": String(localized: "Half marathon")
        case "marathon": String(localized: "Marathon")
        default: key
        }
    }
}

extension ProfileSex {
    var label: String {
        switch self {
        case .female: String(localized: "Female")
        case .male: String(localized: "Male")
        case .unspecified: String(localized: "Prefer not to say")
        }
    }
}

extension ProfileUnits {
    var label: String {
        switch self {
        case .metric: String(localized: "Kilometres")
        case .imperial: String(localized: "Miles")
        }
    }
}

extension ProfileEntry {
    /// The text of a number field.
    subscript(field: ProfileField) -> String {
        get {
            switch field {
            case .birthYear: birthYear
            case .maxHr: maxHr
            case .restingHr: restingHr
            case .thresholdHr: thresholdHr
            case .name: name
            case .raceDate: raceDate ?? ""
            }
        }
        set {
            switch field {
            case .birthYear: birthYear = newValue
            case .maxHr: maxHr = newValue
            case .restingHr: restingHr = newValue
            case .thresholdHr: thresholdHr = newValue
            case .name: name = newValue
            case .raceDate: raceDate = newValue.isEmpty ? nil : newValue
            }
        }
    }
}
