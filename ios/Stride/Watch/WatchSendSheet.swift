import StrideEngine
import SwiftUI
import UIKit
import WorkoutKit

/// Accessibility identifiers of "Send to Apple Watch", shared with the tests.
enum WatchID {
    static let button = "plan.watch"
    static let sheet = "watch.sheet"
    static let send = "watch.send"
    static let close = "watch.close"
    static let empty = "watch.empty"
    static let demo = "watch.demo"
    static func row(_ key: String) -> String { "watch.session.\(key)" }
    static func preview(_ key: String) -> String { "watch.preview.\(key)" }
}

/// "Send to Apple Watch" (IOS-091), the item next to the calendar export in the plan's export menu.
struct WatchSendMenuItem: View {
    @Binding var open: Bool

    var body: some View {
        Button(WatchText.send, systemImage: "applewatch") { open = true }
            .accessibilityIdentifier(WatchID.button)
    }
}

/// Presents the coming week's workouts when `open`, and sends the week again after a re-plan, an undo, a new plan
/// or a new day once the user has sent it.
struct WatchSendPresenter: ViewModifier {
    let key: String
    @Binding var open: Bool
    @State private var model: WatchSendModel

    init(key: String, open: Binding<Bool>, context: PlanContext, scheduler: any WatchWorkoutScheduling) {
        self.key = key
        _open = open
        _model = State(wrappedValue: WatchSendModel(context: context, scheduler: scheduler))
    }

    func body(content: Content) -> some View {
        content
            .task(id: key) { await model.resendIfNeeded(key: key) }
            // A full-screen cover, as the check-in: an iPad form sheet leaves the dimmed plan around it, whose text is
            // out of VoiceOver's reach (the audit's "potentially inaccessible text").
            .fullScreenCover(isPresented: $open) {
                WatchSendSheet(model: model, key: key) { open = false }
            }
    }
}

extension View {
    /// "Send to Apple Watch" for the saved plan's revision `revision` of `planId`, as of `today`.
    func watchSend(
        planId: String, revision: Int, today: String, open: Binding<Bool>, context: PlanContext,
        scheduler: any WatchWorkoutScheduling = SystemWatchScheduler()
    ) -> some View {
        modifier(
            WatchSendPresenter(
                key: WatchSendMemory.key(planId: planId, revision: revision, today: today), open: open,
                context: context, scheduler: scheduler))
    }
}

/// The week's workouts, each with its fallbacks and a preview, and "Send".
struct WatchSendSheet: View {
    @Bindable var model: WatchSendModel
    let key: String
    let onClose: () -> Void
    @Environment(\.openURL) private var openURL

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: Spacing.step4) {
                    PlanBodyText(WatchText.intro, muted: true)
                    if model.loaded && model.sessions.isEmpty {
                        PlanBodyText(WatchText.empty)
                            .accessibilityIdentifier(WatchID.empty)
                    }
                    ForEach(model.sessions) { session in
                        WatchSessionRow(session: session)
                    }
                    // Shown only with something to send: a dimmed button fails the contrast audit.
                    if model.isDemo, !model.sessions.isEmpty {
                        PlanBodyText(WatchText.demo)
                            .accessibilityIdentifier(WatchID.demo)
                    } else if !model.sessions.isEmpty {
                        Button(WatchText.send, systemImage: "applewatch") {
                            Task { await model.send(key: key) }
                        }
                        .buttonStyle(.stridePrimary)
                        .disabled(model.step == .working)
                        .accessibilityIdentifier(WatchID.send)
                    }
                }
                .padding(Spacing.step5)
                .frame(maxWidth: 700, alignment: .leading)
                .frame(maxWidth: .infinity)
            }
            .background(BrandColors.background.color.ignoresSafeArea())
            .navigationTitle(WatchText.title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(WatchText.close, action: onClose)
                        .accessibilityIdentifier(WatchID.close)
                }
            }
        }
        .accessibilityIdentifier(WatchID.sheet)
        .task { await model.prepare() }
        .alert(alertTitle, isPresented: alerting) {
            if model.step == .denied {
                Button(WatchText.openSettings) {
                    model.dismiss()
                    if let settings = URL(string: UIApplication.openSettingsURLString) {
                        openURL(settings)
                    }
                }
                Button(WatchText.cancel, role: .cancel) { model.dismiss() }
            } else {
                Button(WatchText.okay, role: .cancel) { model.dismiss() }
            }
        } message: {
            Text(alertMessage)
        }
    }

    private var alerting: Binding<Bool> {
        Binding(
            get: {
                switch model.step {
                case .unsupported, .denied, .sent: true
                case .idle, .working: false
                }
            },
            set: { shown in if !shown { model.dismiss() } })
    }

    private var alertTitle: String {
        switch model.step {
        case .unsupported: WatchText.unsupportedTitle
        case .denied: WatchText.deniedTitle
        default: WatchText.sentTitle
        }
    }

    private var alertMessage: String {
        switch model.step {
        case .unsupported: WatchText.unsupportedMessage
        case .denied: WatchText.deniedMessage
        case .sent(let count): WatchText.sent(count)
        default: ""
        }
    }
}

/// One session: its day and name, what a fallback changes, and the system's workout preview.
struct WatchSessionRow: View {
    let session: WatchSession
    @State private var previewing = false

    var body: some View {
        HStack(alignment: .top, spacing: Spacing.step3) {
            VStack(alignment: .leading, spacing: Spacing.step2) {
                PlanBodyText(PlanDates.day(session.date), muted: true)
                PlanBodyText(session.workout.displayName, weight: .semiBold)
                ForEach(Array(session.workout.fallbacks.enumerated()), id: \.offset) { _, fallback in
                    PlanBodyText(WatchText.fallback(fallback), muted: true)
                }
            }
            .accessibilityElement(children: .combine)
            .frame(maxWidth: .infinity, alignment: .leading)
            Button(WatchText.preview) { previewing = true }
                .buttonStyle(.strideText)
                .accessibilityLabel(WatchText.previewLabel(session.workout.displayName))
                .accessibilityIdentifier(WatchID.preview(session.key))
        }
        .accessibilityIdentifier(WatchID.row(session.key))
        .workoutPreview(WatchWorkoutBuilder.workoutPlan(session.workout), isPresented: $previewing)
    }
}
