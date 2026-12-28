import StrideEngine
import SwiftUI

/// What the buttons of the last step do.
enum OnboardingAction: Equatable, Sendable {
    case connect
    case retry
    case leave(OnboardingDestination)
}

/// The last step in the app: it follows the import and does what is tapped.
struct OnboardingFinishRoute: View {
    let model: OnboardingModel
    let onFinish: @MainActor (OnboardingDestination) -> Void

    @Environment(SyncController.self) private var sync: SyncController?
    @Environment(ImportCenter.self) private var imports: ImportCenter?

    var body: some View {
        OnboardingFinish(model: model, state: state, onAction: act)
            // What is stored grows while an import runs, and is read once more when it ends.
            .task(id: state.isUnderWay) {
                await model.refresh()
                while state.isUnderWay, !Task.isCancelled {
                    try? await Task.sleep(for: .seconds(1))
                    await model.refresh()
                }
            }
            // Apple Health was turned on before Stride was closed: read it now.
            .onAppear {
                guard model.source == .appleHealth, model.health == .idle else { return }
                Task { await model.readHealth() }
            }
    }

    private var state: OnboardingImport {
        OnboardingImport.of(
            model.source, facts: model.facts, sync: sync?.progress ?? .idle,
            hasSynced: sync?.lastSyncEpochSec != nil, health: model.health,
            importingFiles: imports?.isImporting ?? false)
    }

    private func act(_ action: OnboardingAction) {
        Task {
            switch action {
            case .connect:
                await model.connect { imports?.isPicking = true }
            case .retry:
                if model.source == .appleHealth {
                    await model.readHealth()
                } else {
                    _ = await sync?.syncNow()
                }
            case .leave(let destination):
                if let done = await model.finish(destination) { onFinish(done) }
            }
        }
    }
}

/// The last step: connect the chosen source and see what came in, or start with the demo or with nothing. What
/// snapshots render.
struct OnboardingFinish: View {
    let model: OnboardingModel
    let state: OnboardingImport
    var onAction: (OnboardingAction) -> Void = { _ in }
    var locale: Locale = .autoupdatingCurrent

    private var source: OnboardingSource { model.source ?? .later }

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.large) {
            words
            OnboardingGuidance(screening: model.screening)
            if let failure = model.failure {
                Text(failure)
                    .font(StrideFont.body(TypeScale.medium))
                    .foregroundStyle(StrideTone.critical.textColor.color)
                    .accessibilityIdentifier(OnboardingID.failure)
            }
            VStack(alignment: .leading, spacing: FloodlitSpacing.medium) { actions }
        }
    }

    // MARK: - What it says

    @ViewBuilder private var words: some View {
        if source.imports {
            if state == .notConnected {
                OnboardingTitle(title: OnboardingText.connectTitle, subtitle: OnboardingText.connectHint(source))
            } else {
                OnboardingTitle(title: importTitle)
                VStack(alignment: .leading, spacing: FloodlitSpacing.large) { progress }
                    .accessibilityElement(children: .contain)
                    .accessibilityIdentifier(OnboardingID.progress)
            }
        } else {
            OnboardingTitle(
                title: OnboardingText.ready(model.profile.form.name.trimmingCharacters(in: .whitespaces)),
                subtitle: source == .demo ? OnboardingText.finishDemo : OnboardingText.finishEmpty(model.screening))
        }
    }

    private var importTitle: String {
        guard case .done(let found) = state else { return OnboardingText.importTitle }
        return found.runs == 0 ? OnboardingText.nothingTitle : OnboardingText.foundTitle
    }

    @ViewBuilder private var progress: some View {
        switch state {
        case .notConnected:
            EmptyView()
        case .starting:
            StrideHero(
                tone: .calm, tag: OnboardingText.importTag, title: OnboardingText.starting,
                supporting: OnboardingText.startingHint)
        case .running(let label, let share, let runs):
            StrideHero(
                tone: .calm, tag: OnboardingText.importTag, title: label, supporting: OnboardingText.canLeave,
                number: runs > 0 ? number(runs) : nil
            ) {
                if let share {
                    ProgressView(value: Double(share.done), total: Double(share.total))
                        .tint(FloodlitColors.onHero.color)
                }
            }
        case .failed(let message, _):
            NoticeCard(
                title: OnboardingText.importFailed, text: message, icon: .system("exclamationmark.triangle"))
        case .done(let found):
            if found.runs == 0 {
                OnboardingWords(text: OnboardingText.nothing(source))
            } else {
                summary(found)
            }
        }
    }

    private func number(_ runs: Int) -> HeroNumber {
        HeroNumber(value: String(runs), unit: OnboardingText.runs(runs))
    }

    @ViewBuilder private func summary(_ found: ImportedRuns) -> some View {
        StrideHero(
            tag: OnboardingText.foundTag,
            title: found.since.map { OnboardingText.since(GarminKeyDates.display($0, locale: locale)) },
            supporting: OnboardingText.foundNext(source), number: number(found.runs))
        if let longest = found.longest {
            RowGroup {
                GroupItem {
                    StatRow([
                        StatItem(label: OnboardingText.longest, value: longest, unit: found.distanceUnit),
                        StatItem(
                            label: OnboardingText.races, value: String(found.races),
                            caption: found.races > 0 ? OnboardingText.racesHint : nil),
                    ])
                }
            }
        }
    }

    // MARK: - The way on

    /// One main action that fits how the import stands, and a way out that always works.
    @ViewBuilder private var actions: some View {
        if source == .demo {
            button(OnboardingText.openDemo, id: OnboardingID.demo, .leave(.demo))
        } else {
            mainAction
            StrideButton(
                needsConnection ? OnboardingText.doLater : OnboardingText.goToToday, kind: .tonal,
                action: { onAction(.leave(.today)) }
            )
            .disabled(model.working)
            .accessibilityIdentifier(OnboardingID.today)
            if source == .later {
                StrideButton(OnboardingText.tryDemo, kind: .text) { onAction(.leave(.demo)) }
                    .disabled(model.working)
                    .accessibilityIdentifier(OnboardingID.demo)
            }
        }
    }

    @ViewBuilder private var mainAction: some View {
        if needsConnection {
            button(OnboardingText.connect(source), id: OnboardingID.connect, .connect)
        } else if case .failed = state {
            button(OnboardingText.tryAgain, id: OnboardingID.retry, .retry)
        } else if offersPlan {
            button(OnboardingText.createPlan, id: OnboardingID.plan, .leave(.plan))
        }
    }

    private func button(_ title: String, id: String, _ action: OnboardingAction) -> some View {
        StrideButton(title, isLoading: model.working) { onAction(action) }
            .accessibilityIdentifier(id)
    }

    private var needsConnection: Bool {
        guard source.imports else { return false }
        if case .failed(_, reconnect: true) = state { return true }
        return state == .notConnected
    }

    /// Someone who should see a professional first is not led into a training plan from here.
    private var offersPlan: Bool {
        guard model.screening.cleared else { return false }
        if case .done = state { return true }
        return source == .later
    }
}
