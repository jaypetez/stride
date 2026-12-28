import StrideEngine
import SwiftUI

/// Accessibility identifiers shared with the tests; "progress.records..." are Android's tags
/// (docs/design/revamp/TESTTAGS.md).
enum RacesID {
    static let content = "races.content"
    static let confirm = "progress.records.confirm"
    static let confirmYes = "progress.records.confirm.yes"
    static let confirmNo = "progress.records.confirm.no"
    static let rejected = "progress.records.rejected"
    static let attribution = "races.attribution"

    static func record(_ distance: String) -> String { "races.record.\(distance)" }
    static func race(_ activityId: Int64) -> String { "races.race.\(activityId)" }
    static func action(_ activityId: Int64) -> String { "races.action.\(activityId)" }
}

/// Stores the user's verdicts one after the other, so that the last tap is what stays.
@MainActor
final class VerdictQueue {
    private var last: Task<Bool, Never>?

    var isSaving: Bool { last != nil }

    /// Runs `write` off the main thread once the writes before it are done; false when it failed.
    func save(_ write: @escaping @Sendable () async throws -> Void) async -> Bool {
        let before = last
        let task = Task.detached(priority: .userInitiated) {
            _ = await before?.value
            return (try? await write()) != nil
        }
        last = task
        return await task.value
    }
}

/// Records (IOS-043, RACE-016, IOS-131, Android `RacesScreen`), Progress's Records view: the runs that may have been
/// races, one question at a time; the newest record and the others; then every race. The scorer only proposes: the
/// user's answer always wins. It is stored as a `race_override` row, which a re-sync never rewrites.
struct RacesScreen: View {
    let title: String
    @Environment(\.racesContext) private var context
    @State private var page = NewestLoad<RacesModel>()
    @State private var verdicts = VerdictQueue()
    @State private var showsRejected = false
    @State private var saveFailed = false

    init(title: String = Route.races.title) {
        self.title = title
    }

    var body: some View {
        RacesListView(
            load: page.state, showsRejected: $showsRejected, title: title,
            onAnswer: { activityId, verdict in
                Task { await answer(verdict, about: activityId) }
            },
            onRetry: {
                Task { await reload() }
            }
        )
        .task { await reload() }
        // A finished sync or import, or a new day (a record is new for a week), while the page is on screen.
        .reloadsOnDataChange { await reload() }
        .alert(RacesText.saveErrorTitle, isPresented: $saveFailed) {
            Button(RacesText.okay, role: .cancel) {}
        } message: {
            Text(RacesText.saveErrorMessage)
        }
    }

    private func reload() async {
        let context = context
        await page.load { try RacesLoader.load(context: context) }
    }

    private func answer(_ verdict: RacesVerdict?, about activityId: Int64) async {
        let context = context
        let saved = await verdicts.save {
            try RacesLoader.setVerdict(verdict, activityId: activityId, context: context)
        }
        if saved {
            await reload()
        } else {
            saveFailed = true
        }
    }
}

/// The Records page for a loaded (or loading, or failed) model.
struct RacesListView: View {
    let load: RunsLoad<RacesModel>
    @Binding var showsRejected: Bool
    var title = Route.races.title
    /// The user's answer about a run; nil takes the last one back.
    var onAnswer: (Int64, RacesVerdict?) -> Void = { _, _ in }
    var onRetry: () -> Void = {}

    var body: some View {
        FloodlitPage {
            content
        }
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(Route.races.screenID)
    }

    @ViewBuilder private var content: some View {
        switch load {
        case .loading:
            SkeletonScreen(label: RacesText.loading)
        case .failed:
            ErrorState(message: RacesText.loadErrorMessage, title: RacesText.loadErrorTitle, onRetry: onRetry)
        case .loaded(let model) where model.isEmpty:
            EmptyState(title: RacesText.emptyTitle, message: RacesText.emptyMessage, icon: .brand(.trophy))
        case .loaded(let model):
            RacesContent(model: model, showsRejected: $showsRejected, onAnswer: onAnswer)
        }
    }
}

/// The question, the records, the races and the data's source, top to bottom as Android orders them.
struct RacesContent: View {
    let model: RacesModel
    @Binding var showsRejected: Bool
    var onAnswer: (Int64, RacesVerdict?) -> Void = { _, _ in }
    @State private var answers = 0

    var body: some View {
        // Not lazy: a lazy stack inside the page's own stack guesses the height of the cards it has not drawn, and on the
        // iPad the app stopped answering for minutes after one scroll of this page (run 52265498866).
        VStack(alignment: .leading, spacing: FloodlitSpacing.medium) {
            question
            records
            races
            RacesNote(text: model.attribution)
                .accessibilityIdentifier(RacesID.attribution)
        }
        .strideHaptic(.confirm, trigger: answers)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(RacesID.content)
    }

    @ViewBuilder private var question: some View {
        if let run = model.toConfirm.first {
            SectionHeader(RacesText.confirmTitle) {
                StatusPill(text: RacesText.toCheck(model.toConfirm.count))
            }
            RacesConfirmCard(run: run, onAnswer: answer)
        }
    }

    @ViewBuilder private var records: some View {
        SectionHeader(RacesText.recordsTitle)
        if let latest = model.latest {
            RacesLatestRecord(record: latest)
            RacesRecordTiles(records: model.records)
        } else {
            RacesNote(text: RacesText.recordsEmpty)
        }
        if let missing = model.missing {
            RacesNote(text: missing)
        }
    }

    @ViewBuilder private var races: some View {
        SectionHeader(RacesText.racesTitle)
        if model.history.isEmpty {
            RacesNote(text: RacesText.racesEmpty)
        }
        ForEach(model.history) { run in
            RacesRunCard(run: run, onAnswer: answer)
        }
        if !model.rejected.isEmpty {
            StrideButton(
                showsRejected ? RacesText.hideRejected : RacesText.showRejected(model.rejected.count), kind: .text
            ) {
                showsRejected.toggle()
            }
            .accessibilityIdentifier(RacesID.rejected)
            if showsRejected {
                ForEach(model.rejected) { run in
                    RacesRunCard(run: run, onAnswer: answer)
                }
            }
        }
    }

    private func answer(_ activityId: Int64, _ verdict: RacesVerdict?) {
        answers += 1
        onAnswer(activityId, verdict)
    }
}

/// A muted line of text: an empty section, the distances still to run, the source.
struct RacesNote: View {
    let text: String

    var body: some View {
        Text(text)
            .font(StrideFont.body(TypeScale.small))
            .foregroundStyle(FloodlitColors.textMuted.color)
            .frame(maxWidth: .infinity, alignment: .leading)
            .ownHeight()
    }
}
