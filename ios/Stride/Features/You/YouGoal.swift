import StrideEngine
import SwiftUI

/// You → Goal race (Android `GoalScreen`): the one place for a race that is not in a plan. The form, its rules and its
/// words are the profile's.
struct YouGoalScreen: View {
    @Environment(\.youServices) private var services
    /// The race You counts down to is the saved plan's; nil until it is read.
    @State private var planHasRace: Bool?

    var body: some View {
        YouProfilePage(route: .goal) { model, onSave in
            YouGoalForm(model: model, planHasRace: planHasRace ?? false, onSave: onSave)
        }
        .task {
            let services = services
            planHasRace = await Task.detached { services.goalRace()?.fromPlan ?? false }.value
        }
    }
}

/// The goal form. What snapshots render.
struct YouGoalForm: View {
    @Bindable var model: YouProfileModel
    let planHasRace: Bool
    let onSave: () -> Void

    var body: some View {
        FloodlitPage {
            YouGoalFields(model: model)
            if model.missesProfile {
                Text(YouText.goalNeedsProfile)
                    .font(StrideFont.body(TypeScale.medium))
                    .foregroundStyle(StrideTone.critical.textColor.color)
                    .accessibilityIdentifier(YouID.message)
            }
            YouProfileSave(
                model: model, note: planHasRace ? YouText.goalPlanNote : YouText.goalNote, onSave: onSave)
        }
    }
}

/// A distance or none, then its day. Also on the first start's goal step (IOS-135).
struct YouGoalFields: View {
    @Bindable var model: YouProfileModel

    var body: some View {
        Group {
            SectionHeader(YouProfileText.raceGoal)
            ChoiceChips(
                choices.map { key in
                    SwitchSegment(
                        value: key, label: key.map(RaceLabel.text(for:)) ?? YouProfileText.raceNone,
                        id: "profile.race.\(key ?? "none")")
                }, selected: [model.form.raceDistance], groupLabel: YouProfileText.raceGoal,
                onTap: { model.selectRace($0) })
            if model.form.raceDistance != nil {
                raceDay
            }
        }
    }

    @ViewBuilder private var raceDay: some View {
        DatePicker(YouProfileText.raceDay, selection: $model.raceDay, in: model.today..., displayedComponents: .date)
            .font(StrideFont.body(TypeScale.medium))
            .foregroundStyle(FloodlitColors.text.color)
            .tint(FloodlitColors.action.color)
            .frame(minHeight: Spacing.step10)
            .accessibilityIdentifier(YouProfileID.raceDate)
        if let error = model.error(.raceDate) {
            YouProfileError(text: error, field: .raceDate)
        }
    }

    /// No goal, then the engine's race distances.
    private var choices: [String?] {
        [nil] + model.raceDistances.map { $0.key }
    }
}
