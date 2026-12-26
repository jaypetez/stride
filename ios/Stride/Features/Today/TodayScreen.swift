import StrideEngine
import SwiftUI

/// Accessibility identifiers shared with the UI tests.
enum TodayID {
    static let screen = Route.today.screenID
    static let loading = "today.loading"
    static let empty = "today.empty"
    static let error = "today.error"
    static let form = "today.form"
    static let readiness = "today.readiness"
    static let nextWorkout = "today.nextWorkout"
    static let plan = "today.plan"
    static let checkIn = "today.checkIn"
    static let lastRun = "today.lastRun"
    static let week = "today.week"
    static let wellness = "today.wellness"
    static let syncNow = "today.syncNow"
    static let retry = "today.retry"
}

/// The sync status Today shows above its cards (IOS-032's card).
struct TodaySyncCard: Equatable {
    let progress: SyncProgress
    let lastSync: Date?
}

/// Today in the app (IOS-041): the model over the open database, the sync controller for pull-to-refresh and
/// "Sync now", and a reload whenever a sync finishes. The check-in opens here, with or without a plan (#1134).
struct TodayRoute: View {
    @Environment(SyncController.self) private var sync: SyncController?
    @State private var model = TodayModel.app()
    /// The check-in and the hold's buttons are the plan's.
    @State private var checkIn = PlanModel(context: .live)

    var body: some View {
        TodayScreen(
            state: model.state,
            sync: sync.map { TodaySyncCard(progress: $0.progress, lastSync: $0.lastSyncDate) },
            onRefresh: { [sync, model] in
                // Pull to refresh syncs, then shows what the sync stored.
                if let sync {
                    await sync.syncNow()
                }
                await model.load()
            },
            onRetry: { [model] in Task { await model.retry() } },
            onSyncNow: syncNow,
            holdActions: checkIn.holdActions
        )
        .checkInSheet(checkIn)
        .onChange(of: checkIn.checkInRevision) { [model] in Task { await model.load() } }
        .task { await model.load() }
        // A sync (pull, launch or background) or an import changed the data, or the app came back on a later day
        // (the report is built for the day it loads on, #923): show it.
        .reloadsOnDataChange { [model] in await model.load() }
    }

    /// The empty state's "Sync now"; nil without sync (the unit-test host).
    private var syncNow: (() -> Void)? {
        guard let sync else { return nil }
        return { Task { await sync.syncNow() } }
    }
}

extension SyncController {
    /// When the last sync succeeded, as a date.
    var lastSyncDate: Date? { lastSyncEpochSec.map { Date(timeIntervalSince1970: TimeInterval($0)) } }
}

/// Today (Android `TodayScreen`): form, readiness, the next workout, today's planned session after the adaptation
/// rules with the check-in entry, the last run, the week and wellness, under the sync status. It lays out the
/// engine's text and does no maths (ADR 0012).
struct TodayScreen: View {
    let state: TodayState
    var sync: TodaySyncCard?
    var onRefresh: @Sendable () async -> Void = {}
    var onRetry: () -> Void = {}
    var onSyncNow: (() -> Void)?
    var holdActions = CheckInHoldActions()

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Spacing.step5) {
                if let sync {
                    // Pull to refresh syncs (as on Android); "Sync now" is the empty state's action and You's.
                    SyncStatusBanner(progress: sync.progress, lastSync: sync.lastSync)
                }
                TodayStateContent(state: state, onRetry: onRetry, onSyncNow: onSyncNow, holdActions: holdActions)
            }
            .frame(maxWidth: TodayLayout.maxWidth, alignment: .leading)
            .frame(maxWidth: .infinity)
            .padding(Spacing.step5)
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(TodayID.screen)
        }
        .refreshable { [onRefresh] in await onRefresh() }
        .background(BrandColors.background.color.ignoresSafeArea())
        .navigationTitle(TodayText.title)
        .navigationBarTitleDisplayMode(.inline)
    }
}

/// What Today shows under the sync status for its state: loading, the error, the empty state or the cards.
struct TodayStateContent: View {
    let state: TodayState
    var onRetry: () -> Void = {}
    var onSyncNow: (() -> Void)?
    var holdActions = CheckInHoldActions()

    var body: some View {
        // A hold comes first, also without runs or a plan.
        if case .loaded(let report) = state, let checkIn = report.checkIn, checkIn.phase != nil {
            CheckInHoldCard(state: checkIn, actions: holdActions)
        }
        switch state {
        case .loading:
            HStack(spacing: Spacing.step3) {
                ProgressView()
                Text(TodayText.loading)
                    .font(StrideFont.body(TypeScale.medium))
                    .foregroundStyle(BrandColors.textMuted.color)
            }
            .accessibilityElement(children: .combine)
            .accessibilityIdentifier(TodayID.loading)
        case .failed:
            TodayMessage(
                title: TodayText.loadErrorTitle, message: TodayText.loadErrorMessage, action: TodayText.tryAgain,
                actionID: TodayID.retry, onAction: onRetry
            )
            .accessibilityIdentifier(TodayID.error)
        case .loaded(let report) where report.isEmpty:
            TodayMessage(
                title: TodayText.emptyTitle, message: TodayText.emptyMessage, action: TodayText.syncNow,
                actionID: TodayID.syncNow, onAction: onSyncNow
            )
            .accessibilityIdentifier(TodayID.empty)
        case .loaded(let report):
            TodayCards(report: report, onCheckIn: holdActions.onCheckIn)
        }
    }
}

/// Layout tokens of the Today screen.
enum TodayLayout {
    /// Cards stop growing here on a wide iPad window, so lines stay readable.
    static let maxWidth: CGFloat = 720
}

/// The cards, in Android's order.
struct TodayCards: View {
    let report: TodayReport
    var onCheckIn: () -> Void = {}

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step5) {
            TodayFormCardView(form: report.form, held: report.checkIn?.phase != nil)
            if let readiness = report.readiness {
                TodayReadinessCardView(readiness: readiness)
            }
            if let workout = report.nextWorkout {
                TodayWorkoutCardView(workout: workout)
            }
            if report.hasPlan || report.plan != nil {
                TodayPlanCardView(plan: report.plan, onCheckIn: onCheckIn)
            } else {
                Button(TodayText.checkIn, action: onCheckIn)
                    .buttonStyle(.strideOutlined)
                    .accessibilityIdentifier(TodayID.checkIn)
            }
            if let run = report.lastRun {
                NavigationLink(value: Route.activityDetail(activityId: run.activityId)) {
                    TodayLastRunCardView(run: run)
                }
                .buttonStyle(.plain)
                .accessibilityHint(TodayText.openRunHint)
                .accessibilityIdentifier(TodayID.lastRun)
            }
            TodayWeekCardView(week: report.week)
            if let wellness = report.wellness {
                TodayWellnessView(wellness: wellness)
            }
        }
    }
}

/// The empty and error states: a title, a message and one action.
struct TodayMessage: View {
    let title: String
    let message: String
    let action: String
    let actionID: String
    var onAction: (() -> Void)?

    var body: some View {
        StrideCard {
            VStack(alignment: .leading, spacing: Spacing.step3) {
                StrideIcon.personSimpleRun.image
                    .resizable()
                    .scaledToFit()
                    .frame(width: Spacing.step10, height: Spacing.step10)
                    .foregroundStyle(BrandColors.accentText.color)
                    .accessibilityHidden(true)
                Text(title)
                    .font(StrideFont.body(TypeScale.large, weight: .semiBold))
                    .foregroundStyle(BrandColors.text.color)
                    .accessibilityAddTraits(.isHeader)
                Text(message)
                    .font(StrideFont.body(TypeScale.medium))
                    .foregroundStyle(BrandColors.textMuted.color)
                    .fixedSize(horizontal: false, vertical: true)
                if let onAction {
                    Button(action, action: onAction)
                        .buttonStyle(.stridePrimary)
                        .accessibilityIdentifier(actionID)
                }
            }
        }
        .accessibilityElement(children: .contain)
    }
}

#Preview("Error") {
    NavigationStack {
        TodayScreen(state: .failed)
    }
}
