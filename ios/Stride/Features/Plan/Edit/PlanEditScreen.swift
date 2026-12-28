import StrideEngine
import SwiftUI

/// "Change your plan" in the app (IOS-126): the model over the open database, read again whenever a sync finishes, a
/// check-in or the plan changes, or the day does.
struct PlanEditRoute: View {
    @Environment(\.planContext) private var context
    @Environment(AppNavigation.self) private var navigation: AppNavigation?
    @State private var model: PlanEditModel?

    var body: some View {
        ZStack {
            if let model {
                PlanEditScreen(model: model) { [navigation] in
                    navigation?.open(NavigationTarget(destination: .plan))
                }
            } else {
                FloodlitPage { SkeletonScreen(label: PlanEditText.loading) }
            }
        }
        .task {
            let model = self.model ?? PlanEditModel(context: context)
            self.model = model
            await model.load()
        }
        .reloadsOnDataChange { [model] in await model?.load() }
    }
}

/// The page (Android `PlanEditScreen`): each change is shown in plain words before it is made, and can be undone after.
struct PlanEditScreen: View {
    let model: PlanEditModel
    var onOpenPlan: () -> Void = {}
    @State private var scroll = ScrollPosition(edge: .top)

    var body: some View {
        FloodlitPage(subtitle: PlanEditText.subtitle) {
            PlanEditPageContent(model: model, onOpenPlan: onOpenPlan)
        }
        .scrollPosition($scroll)
        .scrollDismissesKeyboard(.interactively)
        .navigationTitle(PlanEditText.title)
        .navigationBarTitleDisplayMode(.inline)
        .planChangeSheet(model.change) { Task { await model.apply() } }
        .strideHaptic(.confirm, trigger: model.change.successes)
        .strideHaptic(.reject, trigger: model.change.failures)
        // What came of a change stands at the top.
        .onChange(of: model.change.notice) { _, notice in
            if notice != nil { scroll.scrollTo(edge: .top) }
        }
    }
}

/// What the page shows for its state, without the scroll view.
struct PlanEditPageContent: View {
    let model: PlanEditModel
    var onOpenPlan: () -> Void = {}

    var body: some View {
        switch model.state {
        case .loading:
            SkeletonScreen(label: PlanEditText.loading)
                .accessibilityIdentifier(PlanEditID.loading)
        case .failed:
            ErrorState(
                message: TodayText.loadErrorMessage, title: TodayText.loadErrorTitle, retryLabel: TodayText.tryAgain,
                onRetry: { Task { await model.retry() } }
            )
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(PlanEditID.error)
        case .paused(let today):
            VStack(alignment: .leading, spacing: FloodlitSpacing.large) {
                SafetyStopHero(today: today, messages: [])
                FloodlitCard(title: PlanPageText.pausedTitle) {
                    CheckInLine(PlanPageText.pausedText)
                }
            }
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(PlanEditID.paused)
        case .noPlan:
            EmptyState(
                title: PlanEditText.none, message: PlanEditText.noneText, icon: .brand(.calendar),
                actionLabel: PlanEditText.backToPlan, action: onOpenPlan
            )
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(PlanEditID.none)
        case .loaded(let content):
            VStack(alignment: .leading, spacing: FloodlitSpacing.large) {
                if let notice = model.change.notice {
                    PlanChangeNoticeCard(notice: notice, isUndoing: model.change.isUndoing) {
                        Task { await model.undo() }
                    }
                }
                if let page = model.page, let form = model.form {
                    sections(PlanEditFields(model: model, page: page, form: form, content: content))
                }
            }
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(Route.planEdit.screenID)
        }
    }

    @ViewBuilder private func sections(_ fields: PlanEditFields) -> some View {
        section(.move, icon: .system("arrow.up.arrow.down")) { PlanMoveView(model: model) }
        section(.timeOff, icon: .system("bed.double")) { fields.timeOff }
        section(.days, icon: .brand(.calendar)) { fields.days }
        if fields.page.hasRace {
            section(.race, icon: .system("target")) { fields.race }
            section(.tuneUp, icon: .system("flag.checkered")) { fields.tuneUp }
        }
    }

    private func section(
        _ section: PlanEditSection, icon: StrideGlyph, @ViewBuilder content: @escaping () -> some View
    ) -> some View {
        PlanEditCard(
            section: section, icon: icon, isOpen: model.section == section, onToggle: { model.toggle(section) },
            content: content)
    }
}

/// One kind of change: its name and what it does, opening to its controls.
struct PlanEditCard<Content: View>: View {
    let section: PlanEditSection
    let icon: StrideGlyph
    let isOpen: Bool
    let onToggle: () -> Void
    @ViewBuilder let content: () -> Content
    @Environment(\.strideMotion) private var motion

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Button {
                withAnimation(motion.effects, onToggle)
            } label: {
                HStack(spacing: FloodlitSpacing.large) {
                    SideBySide(alignment: .center, spacing: FloodlitSpacing.large) {
                        IconTile(icon: icon)
                        VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
                            CheckInLine(PlanEditText.title(section), weight: .semiBold)
                            CheckInLine(PlanEditText.hint(section), isQuiet: true)
                        }
                    }
                    GlyphImage(.system(isOpen ? "chevron.up" : "chevron.down"), size: 14)
                        .foregroundStyle(FloodlitColors.textMuted.color)
                }
                .padding(FloodlitSpacing.large)
                .contentShape(Rectangle())
            }
            .buttonStyle(.floodlitPress)
            .accessibilityElement(children: .combine)
            .accessibilityAddTraits([.isButton, .isHeader])
            .accessibilityValue(isOpen ? PlanEditText.open : PlanEditText.closed)
            .accessibilityIdentifier(PlanEditID.section(section))
            if isOpen {
                VStack(alignment: .leading, spacing: FloodlitSpacing.large) { content() }
                    .padding(.horizontal, FloodlitSpacing.large)
                    .padding(.bottom, FloodlitSpacing.large)
                    .environment(\.isInsideCard, true)
            }
        }
        .foregroundStyle(FloodlitColors.text.color)
        .frame(maxWidth: .infinity, alignment: .leading)
        .ownHeight()
        .background(FloodlitColors.surface.color, in: RoundedRectangle(cornerRadius: FloodlitRadius.xLarge))
    }
}
