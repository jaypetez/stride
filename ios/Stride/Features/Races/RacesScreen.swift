import StrideEngine
import SwiftUI

/// Accessibility identifiers shared with the tests.
enum RacesID {
    static let content = "races.content"
    static let retry = "races.retry"
    static let togglePossible = "races.togglePossible"
    static let attribution = "races.attribution"

    static func record(_ distance: String) -> String { "races.record.\(distance)" }
    static func race(_ activityId: Int64) -> String { "races.race.\(activityId)" }
    static func action(_ activityId: Int64) -> String { "races.action.\(activityId)" }
}

/// Races & records (IOS-043, RACE-016, Android `RacesScreen`): personal records with the medal art, then every race
/// and near-miss the scorer found. The user confirms or rejects each one, and their choice always wins over the
/// scorer; it is stored as a `race_override` row, which a re-sync never rewrites.
struct RacesScreen: View {
    let title: String
    @Environment(\.racesContext) private var context
    @State private var load = RunsLoad<RacesModel>.loading
    @State private var showPossible = false

    init(title: String = Route.races.title) {
        self.title = title
    }

    var body: some View {
        RacesListView(
            load: load, showPossible: $showPossible, title: title,
            onAction: { activityId, action in
                Task { await apply(action, to: activityId) }
            },
            onRetry: {
                Task { await reload() }
            }
        )
        .task { await reload() }
    }

    private func reload() async {
        let context = context
        let result = await Task.detached { try? RacesLoader.load(context: context) }.value
        load = result.map { RunsLoad.loaded($0) } ?? .failed
    }

    private func apply(_ action: RacesRaceModel.Action, to activityId: Int64) async {
        let context = context
        let verdict = action.verdict
        let saved = await Task.detached {
            (try? RacesLoader.setVerdict(verdict, activityId: activityId, context: context)) != nil
        }.value
        if saved {
            await reload()
        } else {
            load = .failed
        }
    }
}

/// Races & records for a loaded (or loading, or failed) model.
struct RacesListView: View {
    let load: RunsLoad<RacesModel>
    @Binding var showPossible: Bool
    var title = Route.races.title
    var onAction: (Int64, RacesRaceModel.Action) -> Void = { _, _ in }
    var onRetry: () -> Void = {}

    var body: some View {
        content
            .background(BrandColors.background.color.ignoresSafeArea())
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(Route.races.screenID)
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
                icon: .trophy, onRetry: onRetry)
        case .loaded(let model) where model.isEmpty:
            RunsMessage(title: RacesText.emptyTitle, message: RacesText.emptyMessage, icon: .trophy)
        case .loaded(let model):
            ScrollView {
                RacesContent(model: model, showPossible: $showPossible, onAction: onAction)
            }
        }
    }
}

/// The records, then the races, then the data's source, top to bottom as Android orders them.
struct RacesContent: View {
    let model: RacesModel
    @Binding var showPossible: Bool
    var onAction: (Int64, RacesRaceModel.Action) -> Void = { _, _ in }

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step3) {
            RacesSectionHeader(title: RacesText.recordsTitle)
            if model.records.isEmpty {
                RacesNote(text: RacesText.recordsEmpty)
            }
            ForEach(model.records) { record in
                NavigationLink(value: Route.activityDetail(activityId: record.activityId)) {
                    RacesRecordRow(record: record)
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier(RacesID.record(record.id))
                Divider().overlay(BrandColors.border.color)
            }
            if let missing = model.missing {
                RacesNote(text: missing)
            }
            RacesSectionHeader(title: RacesText.racesTitle)
                .padding(.top, Spacing.step4)
            if model.races.isEmpty {
                RacesNote(text: RacesText.racesEmpty)
            }
            // Races and runs the user decided on are always shown; the scorer's near-misses only on request.
            ForEach(model.races.filter { showPossible || !$0.isPossible }) { race in
                RacesRaceCard(race: race) { onAction(race.id, race.action) }
            }
            if model.possibleCount > 0 {
                Button(showPossible ? RacesText.hidePossible : RacesText.showPossible(model.possibleCount)) {
                    showPossible.toggle()
                }
                .buttonStyle(.strideText)
                .accessibilityIdentifier(RacesID.togglePossible)
            }
            RacesNote(text: model.attribution)
                .accessibilityIdentifier(RacesID.attribution)
        }
        .padding(Spacing.step5)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(RacesID.content)
    }
}

/// A section's title ("Personal records", "Races").
struct RacesSectionHeader: View {
    let title: String

    var body: some View {
        Text(title)
            .font(StrideFont.body(TypeScale.small, weight: .semiBold))
            .foregroundStyle(BrandColors.accentText.color)
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityAddTraits(.isHeader)
    }
}

/// A muted line of text: an empty section, the distances still to run, the source.
struct RacesNote: View {
    let text: String

    var body: some View {
        Text(text)
            .font(StrideFont.body(TypeScale.small))
            .foregroundStyle(BrandColors.textMuted.color)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.vertical, Spacing.step2)
    }
}
