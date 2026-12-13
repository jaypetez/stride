import StrideEngine
import SwiftUI

/// Accessibility identifiers shared with the tests.
enum RunsID {
    static let list = "runs.list"
    static let races = "runs.races"
    static let retry = "runs.retry"
    static let importFit = "runs.import"

    static func row(_ activityId: Int64) -> String { "runs.row.\(activityId)" }
}

/// Runs (IOS-042, Android `ActivitiesScreen`): every synced activity, newest first, grouped by month.
struct RunsScreen: View {
    @Environment(\.runsContext) private var context
    @State private var load = RunsLoad<RunsListModel>.loading

    var body: some View {
        RunsListView(load: load) {
            Task { await reload() }
        }
        .task { await reload() }
    }

    private func reload() async {
        let context = context
        let result = await Task.detached { try? RunsLoader.list(context: context) }.value
        load = result.map { RunsLoad.loaded($0) } ?? .failed
    }
}

/// The runs list for a loaded (or loading, or failed) model.
struct RunsListView: View {
    let load: RunsLoad<RunsListModel>
    var onRetry: () -> Void = {}
    /// The window's FIT import (IOS-034); absent in previews and snapshots, which then show no import button.
    @Environment(ImportCenter.self) private var importCenter: ImportCenter?

    var body: some View {
        content
            .background(BrandColors.background.color.ignoresSafeArea())
            .navigationTitle(Route.activities.title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .primaryAction) {
                    NavigationLink(value: Route.races) {
                        StrideIcon.trophy.image
                            .foregroundStyle(BrandColors.accentText.color)
                    }
                    .accessibilityLabel("Races and personal records")
                    .accessibilityIdentifier(RunsID.races)
                }
                if let importCenter {
                    ToolbarItem(placement: .primaryAction) {
                        Button {
                            importCenter.isPicking = true
                        } label: {
                            Image(systemName: "square.and.arrow.down")
                                .foregroundStyle(BrandColors.accentText.color)
                        }
                        .disabled(importCenter.isImporting)
                        .accessibilityLabel(ImportText.button)
                        .accessibilityIdentifier(RunsID.importFit)
                    }
                }
            }
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(Route.activities.screenID)
    }

    @ViewBuilder private var content: some View {
        switch load {
        case .loading:
            ProgressView()
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        case .failed:
            RunsMessage(
                title: "Couldn't load this screen",
                message: "Stride couldn't read your data. It is still on this device; try again.",
                icon: .personSimpleRun, onRetry: onRetry)
        case .loaded(let model) where model.months.isEmpty:
            RunsMessage(
                title: "No runs yet", message: "Your Garmin activities appear here after the first sync.",
                icon: .sneaker)
        case .loaded(let model):
            list(model)
        }
    }

    private func list(_ model: RunsListModel) -> some View {
        List {
            ForEach(model.months) { month in
                Section {
                    ForEach(month.rows) { row in
                        NavigationLink(value: Route.activityDetail(activityId: row.id)) {
                            RunRow(row: row)
                        }
                        .listRowBackground(BrandColors.background.color)
                        .accessibilityIdentifier(RunsID.row(row.id))
                    }
                } header: {
                    Text(month.title)
                        .font(StrideFont.body(TypeScale.small, weight: .semiBold))
                        .foregroundStyle(BrandColors.accentText.color)
                        .accessibilityAddTraits(.isHeader)
                }
            }
        }
        .listStyle(.plain)
        .scrollContentBackground(.hidden)
        .accessibilityIdentifier(RunsID.list)
    }
}

/// One run: name (with the race medal), day and time, then distance, time, pace and load.
struct RunRow: View {
    let row: RunRowModel

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step2) {
            HStack(alignment: .firstTextBaseline, spacing: Spacing.step3) {
                if row.isRace {
                    RaceBadge()
                }
                Text(row.name)
                    .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                    .foregroundStyle(BrandColors.text.color)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            Text(row.when)
                .font(StrideFont.body(TypeScale.small))
                .foregroundStyle(BrandColors.textMuted.color)
            Text(row.metrics.joined(separator: "   "))
                .font(StrideFont.body(TypeScale.small))
                .foregroundStyle(BrandColors.textMuted.color)
        }
        .padding(.vertical, Spacing.step3)
        .frame(minHeight: Spacing.step10)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(accessibilityText)
        .accessibilityHint("Opens the run")
    }

    private var accessibilityText: String {
        let race = row.isRace ? ["Race"] : []
        return (race + [row.name, row.when] + row.metrics).joined(separator: ", ")
    }
}

/// The medal on a run that was a race (RACE-016); VoiceOver reads "Race".
struct RaceBadge: View {
    var body: some View {
        HStack(spacing: Spacing.step2) {
            StrideIcon.medal.image
                .foregroundStyle(BrandColors.accent2Text.color)
                .accessibilityHidden(true)
            Text("Race")
                .font(StrideFont.body(TypeScale.xSmall, weight: .semiBold))
                .foregroundStyle(BrandColors.text.color)
        }
        .padding(.horizontal, Spacing.step3)
        .padding(.vertical, Spacing.step1)
        .background(BrandColors.surfaceRaised.color, in: Capsule())
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Race")
    }
}

/// A full-screen message: empty, or an error with "Try again".
struct RunsMessage: View {
    let title: String
    let message: String
    let icon: StrideIcon
    var onRetry: (() -> Void)?

    var body: some View {
        ScrollView {
            VStack(spacing: Spacing.step4) {
                icon.image
                    .resizable()
                    .scaledToFit()
                    .frame(width: Spacing.step10, height: Spacing.step10)
                    .foregroundStyle(BrandColors.accentText.color)
                    .accessibilityHidden(true)
                Text(title)
                    .font(StrideFont.display(TypeScale.xxLarge))
                    .foregroundStyle(BrandColors.text.color)
                    .multilineTextAlignment(.center)
                    .accessibilityAddTraits(.isHeader)
                Text(message)
                    .font(StrideFont.body(TypeScale.medium))
                    .foregroundStyle(BrandColors.textMuted.color)
                    .multilineTextAlignment(.center)
                if let onRetry {
                    Button("Try again", action: onRetry)
                        .buttonStyle(.stridePrimary)
                        .accessibilityIdentifier(RunsID.retry)
                }
            }
            .frame(maxWidth: .infinity)
            .padding(Spacing.step6)
        }
    }
}
