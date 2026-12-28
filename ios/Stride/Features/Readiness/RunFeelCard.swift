import StrideEngine
import SwiftUI

/// Accessibility identifiers shared with the UI tests: Android's tags (docs/design/revamp/TESTTAGS.md).
enum RunFeelID {
    static let card = "run.feel"
    static let sheet = "run.feel.sheet"
    static let note = "run.feel.note"
    static let save = "run.feel.save"
    static let remove = "run.feel.remove"
    static let close = "run.feel.close"
    static let failed = "run.feel.failed"
    /// The button under what a warning sign in the note led to.
    static let noteAction = "run.note.action"

    static func effort(_ effort: Int) -> String { "run.feel.effort.\(effort)" }
}

/// "How did it feel?" for one run, with its sheet (IOS-123; Android `FeelCard`): put it on the run's page. It reads and
/// stores its own answer, and is not there for an activity that is not a run. A warning sign in the note is asked about
/// in the same sheet, with training stopped already (#1313).
struct RunFeelCard: View {
    let activityId: Int64
    @State private var model: RunFeelModel
    @State private var isOpen = false
    @State private var saves = 0
    /// The check-in, which the notice about an older run leads to.
    @State private var plan = PlanModel(context: .live)
    @State private var opensCheckIn = false
    @Environment(AppNavigation.self) private var navigation: AppNavigation?

    init(
        activityId: Int64, store: RunFeelStore = RunFeelStore(store: RunsContext.live.store, clock: AppServices.clock)
    ) {
        self.activityId = activityId
        _model = State(initialValue: RunFeelModel(store: store))
    }

    var body: some View {
        // Empty until the answer is read, and still there for the task below.
        VStack(spacing: 0) {
            if model.isReady {
                RunFeelSummary(feel: model.feel, failed: model.unsaved != nil) {
                    model.opened()
                    isOpen = true
                }
            }
        }
        .task { await model.load(activityId) }
        .strideHaptic(.confirm, trigger: saves)
        .sheet(isPresented: $isOpen, onDismiss: afterSheet) {
            RunFeelSheet(
                model: model,
                onSave: { effort, note in
                    Task {
                        guard await model.save(activityId, effort: effort, note: note) else { return }
                        saves += 1
                        isOpen = false
                    }
                },
                onAnswer: { had in
                    Task {
                        if await model.answerSign(had: had) { isOpen = false }
                    }
                },
                onAction: act,
                onClose: { isOpen = false })
        }
        .checkInSheet(plan)
        .onChange(of: model.failed) { _, failed in
            if failed { AccessibilityNotification.Announcement(ReadinessText.notSaved).post() }
        }
    }

    private func act(on notice: RunNoteNotice) {
        opensCheckIn = notice == .older
        isOpen = false
        if notice == .stopped { navigation?.open(.home) }
    }

    /// One sheet at a time: the check-in opens once this one is gone.
    private func afterSheet() {
        model.closed()
        guard opensCheckIn else { return }
        opensCheckIn = false
        plan.setCheckInOpen(true)
    }
}

/// An invitation while there is no answer, then the runner's own words.
struct RunFeelSummary: View {
    let feel: RunFeelView?
    /// The last try could not be saved.
    var failed = false
    var onOpen: () -> Void = {}

    var body: some View {
        Button(action: onOpen) {
            FloodlitCard {
                SideBySide(alignment: .center) {
                    if let effort = feel?.effort {
                        Text(String(effort))
                            .font(StrideFont.display(NumeralScale.metric, weight: .semiBold))
                            .foregroundStyle(FloodlitColors.text.color)
                            .lineLimit(1)
                            .accessibilityHidden(true)
                    } else {
                        GlyphImage(.system("square.and.pencil"), size: 24)
                            .foregroundStyle(FloodlitColors.action.color)
                    }
                    words
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
            }
        }
        .buttonStyle(.floodlitPress)
        .accessibilityIdentifier(RunFeelID.card)
    }

    private var words: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
            Text(ReadinessText.runFeelTitle)
                .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
            if let effort = feel?.effortText {
                CheckInLine(effort, isQuiet: true)
            }
            if let note = feel?.note {
                CheckInLine(note)
            }
            if feel == nil {
                CheckInLine(ReadinessText.runFeelEmpty, isQuiet: true)
            }
            if failed {
                CheckInProblem(ReadinessText.notSaved)
                    .accessibilityIdentifier(RunFeelID.failed)
            }
        }
    }
}

/// The sheet: an effort from 1 to 10, a note, or both; then the question about a warning sign in the note, or what to do
/// now, alone. Closing it leaves the stop.
struct RunFeelSheet: View {
    let model: RunFeelModel
    /// Neither an effort nor a note: remove the answer.
    let onSave: (_ effort: Int?, _ note: String?) -> Void
    let onAnswer: (_ had: Bool) -> Void
    let onAction: (RunNoteNotice) -> Void
    let onClose: () -> Void
    @AccessibilityFocusState private var focus: CheckInCard?

    init(
        model: RunFeelModel, onSave: @escaping (_ effort: Int?, _ note: String?) -> Void,
        onAnswer: @escaping (_ had: Bool) -> Void, onAction: @escaping (RunNoteNotice) -> Void,
        onClose: @escaping () -> Void
    ) {
        self.model = model
        self.onSave = onSave
        self.onAnswer = onAnswer
        self.onAction = onAction
        self.onClose = onClose
    }

    /// What takes the place of the form.
    private var card: CheckInCard? {
        if model.asking != nil { return .sign }
        return model.notice == nil ? nil : .stop
    }

    var body: some View {
        NavigationStack {
            FloodlitPage {
                if let asking = model.asking {
                    SignQuestionCard(
                        asking: asking, isSaving: model.isAnswering, failed: model.signFailed, focus: $focus,
                        onAnswer: onAnswer)
                } else if let notice = model.notice {
                    RunNoteNoticeCard(notice: notice, focus: $focus) { onAction(notice) }
                } else {
                    RunFeelForm(feel: model.feel, unsaved: model.unsaved, failed: model.failed, onSave: onSave)
                }
            }
            .scrollDismissesKeyboard(.interactively)
            .accessibilityIdentifier(RunFeelID.sheet)
            .navigationTitle(ReadinessText.runFeelTitle)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(TodayText.close, action: onClose)
                        .accessibilityIdentifier(RunFeelID.close)
                }
            }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
        .onChange(of: card) { _, card in
            guard let card else { return }
            Task {
                // The card has to be there first.
                try? await Task.sleep(for: .milliseconds(300))
                focus = card
            }
        }
        .onChange(of: model.signFailed) { _, failed in
            if failed { AccessibilityNotification.Announcement(CheckInText.signFailed).post() }
        }
    }
}

/// What a warning sign in the note led to, when there is nothing to ask: when to call for help first, then one way on.
struct RunNoteNoticeCard: View {
    let notice: RunNoteNotice
    let focus: AccessibilityFocusState<CheckInCard?>.Binding
    let onAction: () -> Void

    var body: some View {
        FloodlitCard(title: notice.title) {
            CheckInLine(PlanAdaptText.emergency, weight: .bold)
                .accessibilityFocused(focus, equals: .stop)
            CheckInLine(notice.text)
            StrideButton(notice.action, action: onAction)
                .accessibilityIdentifier(RunFeelID.noteAction)
        }
    }
}

/// What the sheet holds (Android `FeelForm`). A second tap on an effort takes it back.
struct RunFeelForm: View {
    private static let perRow = 5

    /// The stored answer; nil before.
    let feel: RunFeelView?
    let failed: Bool
    let onSave: (_ effort: Int?, _ note: String?) -> Void
    @State private var effort: Int?
    @State private var note: String
    @State private var taps = 0

    /// `unsaved` is what the last try could not save, to go on from.
    init(
        feel: RunFeelView?, unsaved: RunFeelDraft? = nil, failed: Bool = false,
        onSave: @escaping (_ effort: Int?, _ note: String?) -> Void
    ) {
        self.feel = feel
        self.failed = failed
        self.onSave = onSave
        let start = unsaved ?? RunFeelDraft(effort: feel?.effort, note: feel?.note)
        _effort = State(initialValue: start.effort)
        _note = State(initialValue: start.note ?? "")
    }

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.large) {
            Text(effort.map { ReadinessText.effort($0) } ?? ReadinessText.effortHint)
                .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                .foregroundStyle((effort == nil ? FloodlitColors.textMuted : FloodlitColors.text).color)
                .ownHeight()
            efforts
            noteField
            if failed {
                CheckInProblem(ReadinessText.notSaved)
            }
            StrideButton(ReadinessText.save) { onSave(effort, note) }
                .disabled(isEmpty)
                .accessibilityIdentifier(RunFeelID.save)
            if feel != nil {
                StrideButton(ReadinessText.remove, kind: .text) { onSave(nil, nil) }
                    .accessibilityIdentifier(RunFeelID.remove)
            }
        }
        .strideHaptic(.tick, trigger: taps)
        // A swipe must not throw away what was typed; Close still does.
        .interactiveDismissDisabled(note != (feel?.note ?? ""))
    }

    private var isEmpty: Bool {
        effort == nil && note.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    private var efforts: some View {
        let scale = Array(RunFeel.effortScale)
        return VStack(spacing: FloodlitSpacing.small) {
            ForEach(Array(stride(from: 0, to: scale.count, by: Self.perRow)), id: \.self) { start in
                HStack(spacing: FloodlitSpacing.small) {
                    ForEach(scale.dropFirst(start).prefix(Self.perRow), id: \.self) { choice($0) }
                }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel(ReadinessText.effort)
    }

    private func choice(_ value: Int) -> some View {
        let isSelected = effort == value
        return Button {
            taps += 1
            effort = isSelected ? nil : value
        } label: {
            Text(String(value))
                .font(StrideFont.display(NumeralScale.stat, weight: .semiBold))
                .lineLimit(1)
                .minimumScaleFactor(0.4)
                .foregroundStyle((isSelected ? FloodlitColors.onAction : FloodlitColors.text).color)
                .padding(.horizontal, FloodlitSpacing.xSmall)
                .frame(maxWidth: .infinity, minHeight: Spacing.step10)
                .background(
                    (isSelected ? FloodlitColors.action : FloodlitColors.control).color,
                    in: RoundedRectangle(cornerRadius: FloodlitRadius.medium)
                )
                .contentShape(Rectangle())
                .hoverEffect(.highlight)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(ReadinessText.effortChoice(value))
        .accessibilityAddTraits(isSelected ? .isSelected : [])
        .accessibilityIdentifier(RunFeelID.effort(value))
    }

    private var noteField: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
            CheckInLine(ReadinessText.note, weight: .semiBold)
                .accessibilityHidden(true)
            TextField(
                ReadinessText.note,
                text: Binding(get: { note }, set: { note = RunFeel.limited($0) }),
                axis: .vertical
            )
            .labelsHidden()
            .font(StrideFont.body(TypeScale.medium))
            .foregroundStyle(FloodlitColors.text.color)
            .lineLimit(2...6)
            .padding(FloodlitSpacing.medium)
            .frame(minHeight: Spacing.step10)
            .background(FloodlitColors.control.color, in: RoundedRectangle(cornerRadius: FloodlitRadius.medium))
            // What is typed here must not reach the keyboard's suggestions.
            .autocorrectionDisabled()
            .accessibilityLabel(ReadinessText.note)
            .accessibilityHint(ReadinessText.noteHint)
            .accessibilityIdentifier(RunFeelID.note)
            CheckInLine(ReadinessText.noteHint, isQuiet: true)
        }
    }
}
