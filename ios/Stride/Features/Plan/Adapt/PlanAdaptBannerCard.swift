import StrideEngine
import SwiftUI

/// What the plan-changes banner shows and does (Android `AdaptationBanner`'s state and `AdaptActions`).
struct PlanAdaptBannerContent {
    let snapshot: PlanAdaptSnapshot
    /// What the kept check-ins mean today.
    var checkIn: CheckInSummary?
    var canTakeBack = false
    var holdActions = CheckInHoldActions()
    /// A re-plan or an undo is running.
    var replanning = false
    /// The outcome of the last re-plan, undo or mark, in words.
    var message: String?
    var onReplan: () -> Void = {}
    var onUndo: () -> Void = {}
    var onCheckIn: () -> Void = {}
}

/// The plan-changes banner (Android `AdaptationBanner`, PLAN-064): the change behind this revision with its reasons
/// and per-day changes, what waits for a later day, then "Re-plan now" (Daniels plans), Undo (one level) and the
/// check-in. Every fact is a sentence; nothing relies on colour.
struct PlanAdaptBannerCard: View {
    let content: PlanAdaptBannerContent

    private var banner: PlanAdaptBanner { content.snapshot.banner }

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step5) {
            if let checkIn = content.checkIn {
                CheckInCards(checkIn: checkIn, canTakeBack: content.canTakeBack, actions: content.holdActions)
            }
            changes
        }
    }

    private var stopped: Bool { content.checkIn?.stopped == true }

    private var changes: some View {
        StrideCard(
            title: PlanAdaptText.bannerTitle,
            subtitle: banner.lastChange == nil && banner.pending.isEmpty ? PlanAdaptText.bannerNone : nil
        ) {
            VStack(alignment: .leading, spacing: Spacing.step3) {
                if let message = content.message {
                    PlanBodyText(message, weight: .semiBold)
                }
                if let change = banner.lastChange {
                    PlanChangeSummary(change: change)
                }
                if !banner.pending.isEmpty {
                    PlanHeading(text: PlanAdaptText.pending)
                    ForEach(Array(banner.pending.enumerated()), id: \.offset) { _, line in
                        PlanBodyText(line)
                    }
                }
                actions
            }
        }
    }

    private var actions: some View {
        FlowRows(spacing: Spacing.step3) {
            if content.snapshot.canReplan && !stopped {
                Button(PlanAdaptText.replanNow, action: content.onReplan)
                    .buttonStyle(.strideOutlined)
                    .disabled(content.replanning)
                    .accessibilityIdentifier(PlanID.replanNow)
            }
            if content.snapshot.canUndo && !stopped {
                Button(PlanAdaptText.undo, action: content.onUndo)
                    .buttonStyle(.strideText)
                    .disabled(content.replanning)
                    .accessibilityIdentifier(PlanID.undo)
            }
            Button(PlanAdaptText.checkInOpen, action: content.onCheckIn)
                .buttonStyle(.strideText)
                .accessibilityIdentifier(PlanID.checkInOpen)
        }
    }
}

/// The change behind the current revision: its headline, its reasons, then each changed day.
struct PlanChangeSummary: View {
    let change: PlanChange

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step2) {
            PlanHeading(
                text: PlanAdaptText.headline(change.kind, revision: change.revision, day: PlanDates.day(change.date)))
            ForEach(Array(change.reasons.enumerated()), id: \.offset) { _, reason in
                PlanBodyText(PlanAdaptText.reason(reason))
            }
            ForEach(Array(change.changes.enumerated()), id: \.offset) { _, day in
                PlanDayChangeRow(change: day)
            }
        }
    }
}

/// One changed day: the day, then "Was …, now …", read as one element.
struct PlanDayChangeRow: View {
    let change: PlanDayChange
    var showsReason = false

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step1) {
            PlanBodyText(PlanDates.day(change.date), weight: .bold)
            PlanBodyText(PlanAdaptText.change(before: change.before, after: change.after))
            if showsReason {
                PlanBodyText(change.reason, muted: true)
            }
        }
        .accessibilityElement(children: .combine)
    }
}
