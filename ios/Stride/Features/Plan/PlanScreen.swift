import StrideEngine
import SwiftUI

/// Accessibility identifiers shared with the tests.
enum PlanID {
    static let create = "plan.create"
    static let delete = "plan.delete"
    /// The detail pane beside the week agenda on regular width (IOS-060).
    static let detail = "plan.detail"
    static let retry = "plan.retry"
    static let kind = "plan.kind"
    static let goalTime = "plan.goalTime"
    static let customDistance = "plan.customDistance"
    static let raceDate = "plan.raceDate"

    static let replanNow = "plan.replanNow"
    static let undo = "plan.undo"
    static let checkInOpen = "plan.checkIn"
    static let deleteConfirm = "plan.deleteConfirm"

    static func distance(_ distance: RaceDistance) -> String { "plan.distance.\(distance.rawValue)" }
    static let hero = "plan.hero"
    static let previousWeek = "plan.week.previous"
    static let nextWeek = "plan.week.next"
    static let message = "plan.message"
    static let notice = "plan.notice"
    static let noticeUndo = "plan.notice.undo"
    static let noticeDays = "plan.notice.days"
    static let limits = "plan.caps"
    static let coach = "plan.coach"
    static let paused = "plan.paused"
    static let restore = "plan.restore"
    static let rebuildConfirm = "plan.replan.confirm"

    static func segment(_ segment: PlanSegment) -> String { "plan.segment.\(segment.rawValue)" }
    static func week(_ number: Int) -> String { "plan.week.\(number)" }
    /// A week's distance planned and done.
    static let weekTotals = "plan.week.totals"
    /// A day in the agenda beside the page (iPad).
    static func agendaDay(_ key: PlanDayKey) -> String { "plan.agenda.\(key.week).\(key.day)" }
    /// A session's row, which opens its page.
    static func session(_ key: String) -> String { "plan.session.\(key)" }
    static func sessionActions(_ key: String) -> String { "plan.actions.\(key)" }
    static func mark(_ action: PlanMarkAction) -> String { "plan.mark.\(action.rawValue)" }
    static func runDays(_ days: Int) -> String { "plan.runDays.\(days)" }
    static func longRunDay(_ day: Int) -> String { "plan.longRunDay.\(day)" }
}

/// Plan (IOS-046, IOS-124; Android `PlanScreen`): the plan builder form, or the saved plan's three pages.
struct PlanScreen: View {
    @Environment(\.planContext) private var context
    @State private var model: PlanModel?

    var body: some View {
        // A ZStack, not a Group: the screen's identifier must sit on its own container, or it would replace the
        // form's and the plan's identifiers on the same view.
        ZStack {
            if let model {
                PlanScreenContent(model: model)
            } else {
                ProgressView()
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(Route.plan.screenID)
        .task {
            // The model is made once, but the store is read on every appear: on iPhone the tab keeps this view (and
            // its model) for the app's whole run, so a sync, a units change, a demo switch or a new day went unseen,
            // and a mark could land on another database's plan (#921).
            let current = model ?? PlanModel(context: context)
            model = current
            await current.load()
        }
        .reloadsOnDataChange { await model?.load() }
    }
}

/// The plan screen for a model: loading, an error with "Try again", the stop, the form, or the plan.
struct PlanScreenContent: View {
    @Bindable var model: PlanModel
    @State private var confirmDelete = false
    @State private var confirmRebuild = false
    @Environment(\.planContext) private var context

    var body: some View {
        ZStack { content }
            .background(FloodlitColors.background.color.ignoresSafeArea())
            .navigationTitle(model.snapshot?.saved?.name ?? PlanText.title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                if let snapshot = model.snapshot, let saved = snapshot.saved {
                    ToolbarItem(placement: .primaryAction) {
                        PlanMenu(
                            saved: saved, today: snapshot.today, isStopped: snapshot.isStopped,
                            isBusy: model.replanning, context: context, onRebuild: { rebuild(saved) },
                            onUndo: { Task { await model.undo() } }, onDelete: { confirmDelete = true })
                    }
                }
            }
            .checkInSheet(model)
            // Full screen, as the check-in: the text around an iPad form sheet is out of VoiceOver's reach.
            .fullScreenCover(isPresented: safetyOpen) {
                PlanSafetySheet(lines: model.snapshot?.saved?.season?.safety ?? []) { model.safetyOpen = false }
            }
            .confirmationDialog(PlanPageText.deleteTitle, isPresented: $confirmDelete, titleVisibility: .visible) {
                Button(PlanPageText.deleteConfirm, role: .destructive) {
                    Task { await model.delete() }
                }
                .accessibilityIdentifier(PlanID.deleteConfirm)
                Button(PlanText.cancel, role: .cancel) {}
            } message: {
                Text(PlanPageText.deleteText)
            }
            .confirmationDialog(PlanPageText.rebuildTitle, isPresented: $confirmRebuild, titleVisibility: .visible) {
                Button(PlanPageText.rebuildConfirm) { replan() }
                    .accessibilityIdentifier(PlanID.rebuildConfirm)
                Button(PlanText.cancel, role: .cancel) {}
            } message: {
                Text(PlanPageText.rebuildText)
            }
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(Route.plan.screenID)
    }

    /// The list is closed while training is stopped: there is no plan to show then.
    private var safetyOpen: Binding<Bool> {
        Binding(
            get: { model.safetyOpen && model.snapshot?.saved?.season?.safety.isEmpty == false },
            set: { model.safetyOpen = $0 })
    }

    /// Rebuilds the plan and shows This week, which says what came of it.
    private func replan() {
        model.segment = .week
        Task { await model.replanNow() }
    }

    /// Asks first when a rebuild puts moved runs back.
    private func rebuild(_ saved: SavedPlan) {
        if saved.page?.changes.movedDays.isEmpty == false {
            confirmRebuild = true
        } else {
            replan()
        }
    }

    @ViewBuilder private var content: some View {
        switch model.phase {
        case .loading:
            FloodlitPage { SkeletonScreen(label: PlanPageText.loading) }
        case .failed:
            FloodlitPage {
                ErrorState(
                    message: PlanText.loadErrorMessage, title: PlanText.loadErrorTitle, retryLabel: PlanText.tryAgain,
                    onRetry: { Task { await model.load() } }
                )
                .accessibilityElement(children: .contain)
                .accessibilityIdentifier(PlanID.retry)
            }
        case .loaded(let snapshot):
            if snapshot.isStopped, let checkIn = snapshot.checkIn {
                PlanPausedView(
                    checkIn: checkIn, canTakeBack: snapshot.canTakeBack, hasPlan: snapshot.saved != nil,
                    actions: model.holdActions)
            } else if let saved = snapshot.saved, let page = saved.page {
                PlanPagesView(model: model, saved: saved, page: page) { rebuild(saved) }
            } else {
                PlanFormView(model: model, snapshot: snapshot)
            }
        }
    }
}

/// Body text in the plan's cards.
struct PlanBodyText: View {
    let text: String
    var muted = false
    var weight: BodyWeight = .regular

    init(_ text: String, muted: Bool = false, weight: BodyWeight = .regular) {
        self.text = text
        self.muted = muted
        self.weight = weight
    }

    var body: some View {
        Text(text)
            .font(StrideFont.body(TypeScale.small, weight: weight))
            .foregroundStyle(muted ? BrandColors.textMuted.color : BrandColors.text.color)
            .fixedSize(horizontal: false, vertical: true)
    }
}

/// A section heading in the form.
struct PlanHeading: View {
    let text: String

    var body: some View {
        Text(text)
            .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
            .foregroundStyle(BrandColors.text.color)
            .accessibilityAddTraits(.isHeader)
    }
}

/// A selectable chip (Android `FilterChip`): at least 44 pt tall, the selection in its fill and in VoiceOver.
struct PlanChip: View {
    let label: String
    let selected: Bool
    var accessibilityText: String?
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(label)
                .font(StrideFont.body(TypeScale.small, weight: .semiBold))
                .foregroundStyle(selected ? BrandColors.onAccent.color : BrandColors.text.color)
                .padding(.horizontal, Spacing.step4)
                .padding(.vertical, Spacing.step3)
                .frame(minWidth: Spacing.step10, minHeight: Spacing.step10)
                .background(
                    selected ? BrandColors.accent.color : BrandColors.surfaceRaised.color,
                    in: RoundedRectangle(cornerRadius: Radius.medium)
                )
                .overlay {
                    RoundedRectangle(cornerRadius: Radius.medium)
                        .strokeBorder(BrandColors.border.color, lineWidth: selected ? 0 : 1)
                }
                .contentShape(Rectangle())
                // A pointer over the chip lifts it (IOS-060).
                .hoverEffect(.highlight)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(accessibilityText ?? label)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
}
