import StrideEngine
import SwiftUI

/// The race day of the goal form. Until the runner has picked one there is only a button: a date picker always shows a
/// day, and today would pass for the race's.
struct YouRaceDay: View {
    @Bindable var model: YouProfileModel

    @State private var isPicking = false

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step2) {
            if model.form.raceDate == nil {
                StrideButton(YouProfileText.pickRaceDay, icon: .brand(.calendar), kind: .tonal) { isPicking = true }
                    .accessibilityIdentifier(YouProfileID.pickRaceDate)
            } else {
                DateRow {
                    DatePicker(
                        YouProfileText.raceDay, selection: $model.raceDay, in: model.today...,
                        displayedComponents: .date
                    )
                    .tint(FloodlitColors.action.color)
                    .accessibilityIdentifier(YouProfileID.raceDate)
                } label: {
                    CheckInLine(YouProfileText.raceDay)
                }
            }
            if let error = model.error(.raceDate) {
                YouProfileError(text: error, field: .raceDate)
            }
        }
        .sheet(isPresented: $isPicking) {
            YouRaceDaySheet(today: model.today) { model.raceDay = $0 }
        }
    }
}

/// A calendar to pick the race day from. Its button names the day it takes.
struct YouRaceDaySheet: View {
    let today: Date
    let onPick: (Date) -> Void

    @Environment(\.dismiss) private var dismiss
    @Environment(\.locale) private var locale
    @State private var day: Date

    init(today: Date, onPick: @escaping (Date) -> Void) {
        self.today = today
        self.onPick = onPick
        _day = State(initialValue: today)
    }

    var body: some View {
        NavigationStack {
            FloodlitPage {
                DatePicker(YouProfileText.raceDay, selection: $day, in: today..., displayedComponents: .date)
                    .datePickerStyle(.graphical)
                    .tint(FloodlitColors.action.color)
                StrideButton(YouProfileText.useRaceDay(GarminKeyDates.display(YouDays.key(day), locale: locale))) {
                    onPick(day)
                    dismiss()
                }
                .accessibilityIdentifier(YouProfileID.useRaceDate)
            }
            .navigationTitle(YouProfileText.pickRaceDay)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(YouText.cancel) { dismiss() }
                }
            }
        }
        .presentationDetents([.large])
    }
}
