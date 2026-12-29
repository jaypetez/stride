import StrideEngine
import SwiftUI

/// A form of race week: a page with a Cancel button and, when it saves something, what went wrong with that.
private struct RaceForm<Content: View>: View {
    let title: String
    var closeLabel = RaceWeekText.cancel
    var failed = false
    let onClose: () -> Void
    @ViewBuilder let content: Content

    var body: some View {
        NavigationStack {
            FloodlitPage {
                if failed { RaceNotSaved() }
                content
            }
            .scrollDismissesKeyboard(.interactively)
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(closeLabel, action: onClose)
                        .accessibilityIdentifier(RaceWeekID.close)
                }
            }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }
}

/// The words and the day of an item, or of a new one of the runner's own.
struct RaceItemSheet: View {
    let item: RaceChecklistItem?
    @Bindable var sheets: RaceWeekSheets

    @State private var isRemoving = false

    var body: some View {
        RaceForm(
            title: item == nil ? RaceWeekText.add : RaceWeekText.edit, failed: sheets.failed, onClose: sheets.close
        ) {
            VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
                CheckInLine(RaceWeekText.itemLabel, weight: .semiBold)
                    .accessibilityHidden(true)
                TextField(RaceWeekText.itemLabel, text: $sheets.text)
                    .font(StrideFont.body(TypeScale.medium))
                    .foregroundStyle(FloodlitColors.text.color)
                    .submitLabel(.done)
                    .padding(.horizontal, FloodlitSpacing.large)
                    .frame(minHeight: Spacing.step10)
                    .background(FloodlitColors.control.color, in: RoundedRectangle(cornerRadius: FloodlitRadius.medium))
                    .accessibilityLabel(RaceWeekText.itemLabel)
                    .accessibilityIdentifier(RaceWeekID.itemText)
            }
            Stepper(value: $sheets.daysBefore, in: 0...sheets.firstDay) {
                VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
                    CheckInLine(RaceWeekText.when, isQuiet: true)
                    CheckInLine(RaceWeekText.daysBefore(sheets.daysBefore), weight: .semiBold)
                }
            }
            .frame(minHeight: Spacing.step10)
            .accessibilityIdentifier(RaceWeekID.itemDay)
            StrideButton(RaceWeekText.save, isLoading: sheets.isSaving) { save(sheets.edit) }
                .disabled(sheets.edit == nil)
                .accessibilityIdentifier(RaceWeekID.itemSave)
            if let item {
                StrideButton(RaceWeekText.remove, kind: .text) { isRemoving = true }
                    .accessibilityIdentifier(RaceWeekID.itemRemove)
                    .confirmationDialog(
                        RaceWeekText.removeTitle, isPresented: $isRemoving, titleVisibility: .visible
                    ) {
                        Button(RaceWeekText.removeConfirm, role: .destructive) { save(.remove(item: item.id)) }
                        Button(RaceWeekText.cancel, role: .cancel) {}
                    } message: {
                        Text(RaceWeekText.wording(item))
                    }
            }
        }
    }

    private func save(_ edit: RaceWeekEdit?) { Task { await sheets.save(edit) } }
}

/// The start time of the race, in the time of the place the phone is in.
struct RaceStartTimeSheet: View {
    @Bindable var sheets: RaceWeekSheets

    var body: some View {
        RaceForm(title: RaceWeekText.startTime, failed: sheets.failed, onClose: sheets.close) {
            DatePicker(selection: $sheets.time, displayedComponents: .hourAndMinute) {
                CheckInLine(RaceWeekText.startTime)
            }
            .datePickerStyle(.wheel)
            .labelsHidden()
            .frame(maxWidth: .infinity)
            // The picker's hour is the start's own, whatever zone the phone is in (`RaceTimes`).
            .environment(\.timeZone, .gmt)
            CheckInLine(RaceWeekText.localTime, isQuiet: true)
            StrideButton(RaceWeekText.save, isLoading: sheets.isSaving) { Task { await sheets.save(sheets.edit) } }
                .accessibilityIdentifier(RaceWeekID.saveTime)
        }
    }
}

/// What to stop the race for, one tap away on race day: the check-in's signs in its own words, then the race's.
struct RaceSignsSheet: View {
    let signs: [String]
    let onClose: () -> Void

    var body: some View {
        RaceForm(title: RaceWeekText.signsTitle, closeLabel: RaceWeekText.close, onClose: onClose) {
            RaceSigns(signs: signs)
        }
    }
}

/// What the sheet says, without its bars.
struct RaceSigns: View {
    let signs: [String]

    var body: some View {
        Group {
            StrideHero(tone: .stop, title: RaceWeekText.signsLead) {
                Text(PlanAdaptText.emergency)
                    .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
            }
            RowGroup {
                ForEach(signs, id: \.self) { sign in
                    GroupItem {
                        Text(sign)
                            .font(StrideFont.body(TypeScale.large, weight: .semiBold))
                    }
                }
            }
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(RaceWeekID.signList)
            CheckInLine(RaceWeekText.signsMore, weight: .semiBold)
        }
        .wholeWords(of: signs)
    }
}
