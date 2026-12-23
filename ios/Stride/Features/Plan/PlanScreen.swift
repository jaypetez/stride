import StrideEngine
import SwiftUI

/// Accessibility identifiers shared with the tests.
enum PlanID {
    static let create = "plan.create"
    static let delete = "plan.delete"
    static let deleteBottom = "plan.deleteBottom"
    /// The detail pane beside the week agenda on regular width (IOS-060).
    static let detail = "plan.detail"
    static let summary = "plan.summary"
    static let retry = "plan.retry"
    static let kind = "plan.kind"
    static let goalTime = "plan.goalTime"
    static let customDistance = "plan.customDistance"
    static let raceDate = "plan.raceDate"

    static let replanNow = "plan.replanNow"
    static let undo = "plan.undo"
    static let checkInOpen = "plan.checkIn"
    static let checkInSubmit = "plan.checkIn.submit"
    static let checkInClose = "plan.checkIn.close"
    static let deleteConfirm = "plan.deleteConfirm"

    static func distance(_ distance: RaceDistance) -> String { "plan.distance.\(distance.rawValue)" }
    static func sessionActions(_ key: String) -> String { "plan.session.\(key)" }
    static func symptom(_ symptom: CheckInSymptom) -> String { "plan.checkIn.\(symptom.rawValue)" }
    static func mark(_ action: PlanMarkAction) -> String { "plan.mark.\(action.rawValue)" }
    static func runDays(_ days: Int) -> String { "plan.runDays.\(days)" }
    static func longRunDay(_ day: Int) -> String { "plan.longRunDay.\(day)" }
}

/// Plan (IOS-046, Android `PlanScreen`): the plan builder form, or the saved plan as lanes and splits.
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

/// The plan screen for a model: loading, an error with "Try again", the form, or the plan.
struct PlanScreenContent: View {
    @Bindable var model: PlanModel
    @State private var confirmDelete = false
    @Environment(\.planContext) private var context

    var body: some View {
        ZStack { content }
            .background(BrandColors.background.color.ignoresSafeArea())
            .navigationTitle(PlanText.title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                if let snapshot = model.snapshot, let saved = snapshot.saved {
                    ToolbarItem(placement: .primaryAction) {
                        PlanExportMenu(
                            planId: saved.planId, revision: saved.revision, today: snapshot.today, context: context)
                    }
                    ToolbarItem(placement: .primaryAction) {
                        Button(PlanText.delete, systemImage: "trash") { confirmDelete = true }
                            .accessibilityIdentifier(PlanID.delete)
                    }
                }
            }
            // A full-screen cover, not a sheet: an iPad form sheet is shorter than the check-in's result, so it cut
            // Close off at its bottom edge and left the plan's text half covered around it, out of VoiceOver's reach.
            .fullScreenCover(isPresented: checkInOpen) {
                PlanCheckInSheet(
                    state: model.checkIn,
                    onCheckIn: { symptom in Task { await model.runCheckIn(symptom) } },
                    onClose: { model.setCheckInOpen(false) })
            }
            .confirmationDialog(PlanText.deleteTitle, isPresented: $confirmDelete, titleVisibility: .visible) {
                Button(PlanText.deleteConfirm, role: .destructive) {
                    Task { await model.delete() }
                }
                .accessibilityIdentifier(PlanID.deleteConfirm)
                Button(PlanText.cancel, role: .cancel) {}
            } message: {
                Text(PlanText.deleteText)
            }
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(Route.plan.screenID)
    }

    /// The check-in cover is open; dismissing it forgets the last answer.
    private var checkInOpen: Binding<Bool> {
        Binding(get: { model.checkIn.open }, set: { open in if !open { model.setCheckInOpen(false) } })
    }

    @ViewBuilder private var content: some View {
        switch model.phase {
        case .loading:
            ProgressView()
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        case .failed:
            PlanMessage(title: PlanText.loadErrorTitle, message: PlanText.loadErrorMessage) {
                Task { await model.load() }
            }
        case .loaded(let snapshot):
            if let saved = snapshot.saved {
                PlanContentView(
                    view: saved.view, today: snapshot.today, repairs: model.repairs,
                    adapt: model.bannerContent(saved.adapt),
                    onMark: { key, action in Task { await model.mark(key, action: action) } },
                    onDelete: { confirmDelete = true })
            } else {
                PlanFormView(model: model, snapshot: snapshot)
            }
        }
    }
}

/// A full-screen error with "Try again".
struct PlanMessage: View {
    let title: String
    let message: String
    let onRetry: () -> Void

    var body: some View {
        ScrollView {
            VStack(spacing: Spacing.step4) {
                StrideIcon.calendar.image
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
                Button(PlanText.tryAgain, action: onRetry)
                    .buttonStyle(.stridePrimary)
                    .accessibilityIdentifier(PlanID.retry)
            }
            .frame(maxWidth: .infinity)
            .padding(Spacing.step6)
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
