import StrideEngine
import SwiftUI

/// The AI coach (IOS-051, Android `CoachScreen`): off by default; turned on with the user's own Anthropic key and the
/// Garmin-terms note; then it explains an activity, the fitness trend, today's plan session or the Progress metric it
/// was opened from (NAV-033) from the engine's facts, after the user allows sending them to Anthropic
/// (``CoachConsentView``).
struct CoachScreen: View {
    let activityId: Int64?
    let metric: CoachMetric?
    @State private var model: CoachModel
    /// Consent withdrawn in You stops the coach here too.
    @AppStorage(CoachPreferences.Key.consentVersion) private var storedConsent = 0

    init(
        activityId: Int64?, metric: CoachMetric? = nil, model: @autoclosure () -> CoachModel = CoachLive.model()
    ) {
        self.activityId = activityId
        self.metric = metric
        _model = State(initialValue: model())
    }

    /// What the screen is about: a new one reloads the facts.
    private struct Topic: Hashable {
        let activityId: Int64?
        let metric: CoachMetric?
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Spacing.step5) {
                if model.loading {
                    ProgressView()
                        .frame(maxWidth: .infinity)
                } else if model.isEnabled {
                    CoachContent(model: model)
                } else {
                    CoachSetupCard(model: model)
                }
                Text(model.disclaimer)
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(BrandColors.textMuted.color)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(Spacing.step5)
        }
        .background(BrandColors.background.color.ignoresSafeArea())
        .navigationTitle(Route.coach(activityId: activityId).title)
        .navigationBarTitleDisplayMode(.inline)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(Route.coach(activityId: activityId).screenID)
        .task(id: Topic(activityId: activityId, metric: metric)) {
            await model.load(activityId: activityId, metric: metric)
        }
        .reloadsOnDataChange { [model] in await model.load(activityId: activityId, metric: metric) }
        .onChange(of: storedConsent) { _, version in
            if version < CoachPreferences.consentVersion { model.withdrawConsent() }
        }
        .sheet(isPresented: $model.showsConsent) {
            CoachConsentView(
                lines: model.facts?.lines ?? [], asksAgain: model.asksAgain, onAllow: { model.allowAI() },
                onDecline: { model.declineAI() })
        }
    }
}

/// Turning the coach on: the Garmin-terms note, the key and "Turn on coach" (Android `CoachSetup`).
struct CoachSetupCard: View {
    @Bindable var model: CoachModel

    var body: some View {
        StrideCard(
            title: String(localized: "Turn on the AI coach"),
            subtitle: String(localized: "Optional. Off by default. Uses your own Anthropic API key.")
        ) {
            Text(CoachText.caveat)
                .font(StrideFont.body(TypeScale.medium))
                .foregroundStyle(BrandColors.text.color)
                .fixedSize(horizontal: false, vertical: true)
            Toggle(isOn: $model.caveatAccepted) {
                Text("I have read this and want to use the coach")
                    .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                    .foregroundStyle(BrandColors.text.color)
            }
            .tint(BrandColors.accentText.color)
            .frame(minHeight: Spacing.step10)
            .accessibilityIdentifier("coach.caveat")
            keyField
            Button {
                model.enable()
            } label: {
                Text("Turn on coach").frame(maxWidth: .infinity)
            }
            .buttonStyle(.stridePrimary)
            .accessibilityIdentifier("coach.turnOn")
        }
    }

    private var keyField: some View {
        VStack(alignment: .leading, spacing: Spacing.step2) {
            Text("Anthropic API key")
                .font(StrideFont.body(TypeScale.small, weight: .semiBold))
                .foregroundStyle(BrandColors.text.color)
                .accessibilityHidden(true)
            HStack(spacing: Spacing.step3) {
                Group {
                    if model.keyVisible {
                        TextField("", text: $model.keyInput)
                    } else {
                        SecureField("", text: $model.keyInput)
                    }
                }
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .font(StrideFont.body(TypeScale.medium))
                .foregroundStyle(BrandColors.text.color)
                .accessibilityLabel(Text("Anthropic API key"))
                .accessibilityIdentifier("coach.key")
                Button {
                    model.keyVisible.toggle()
                } label: {
                    Image(systemName: model.keyVisible ? "eye.slash" : "eye")
                        .foregroundStyle(BrandColors.text.color)
                        .frame(minWidth: Spacing.step10, minHeight: Spacing.step10)
                }
                .accessibilityLabel(model.keyVisible ? Text("Hide key") : Text("Show key"))
            }
            .padding(.leading, Spacing.step4)
            .background(BrandColors.surfaceRaised.color, in: RoundedRectangle(cornerRadius: Radius.medium))
            Text(model.message.map(CoachText.message) ?? CoachText.keyHint)
                .font(StrideFont.body(TypeScale.small))
                .foregroundStyle(model.message == nil ? BrandColors.text.color : BrandColors.dangerText.color)
                .fixedSize(horizontal: false, vertical: true)
        }
    }
}

/// Nothing about training while a check-in stops it, whatever the coach was opened about (Android `CoachSafetyStop`).
private struct CoachSafetyStopCard: View {
    let stop: CoachSafetyStop

    var body: some View {
        StrideCard(title: stop.unreadable ? PlanAdaptText.checkInAgainTitle : PlanAdaptText.checkInStopTitle) {
            VStack(alignment: .leading, spacing: Spacing.step3) {
                if stop.unreadable {
                    PlanBodyText(PlanAdaptText.unreadableEmergency, weight: .bold)
                }
                ForEach(stop.messages, id: \.self) { PlanBodyText($0) }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("coach.safetyStop")
    }
}

/// The coach once it is on (Android `CoachContent`): the subject, what is sent, "Explain…", the answer.
struct CoachContent: View {
    let model: CoachModel

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step5) {
            if let stop = model.safetyStop {
                CoachSafetyStopCard(stop: stop)
            } else {
                explanation
            }
            CoachConsentStatus(model: model)
            turnOff
        }
    }

    private var turnOff: some View {
        Button {
            model.disable()
        } label: {
            // The label itself is the 44 pt target: the style's minimum height alone left a 20 pt hit area.
            Text("Turn off coach and delete key")
                .frame(minHeight: Spacing.step10)
                .contentShape(Rectangle())
        }
        .buttonStyle(.strideText)
        .accessibilityIdentifier("coach.turnOff")
    }

    private var explanation: some View {
        VStack(alignment: .leading, spacing: Spacing.step5) {
            subjects
            if let facts = model.facts {
                StrideCard(
                    title: String(localized: "What Stride sends"),
                    subtitle: String(localized: "Only these computed numbers go to Anthropic.")
                ) {
                    CoachFactRows(lines: facts.lines)
                }
                askButton
            } else if model.noData {
                StrideCard(title: String(localized: "Nothing to explain yet"), subtitle: nil) {
                    Text(CoachText.noData(model.subject))
                        .font(StrideFont.body(TypeScale.medium))
                        .foregroundStyle(BrandColors.text.color)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            if let message = model.message {
                Text(CoachText.message(message))
                    .font(StrideFont.body(TypeScale.medium))
                    .foregroundStyle(BrandColors.dangerText.color)
                    .fixedSize(horizontal: false, vertical: true)
            }
            if let answer = model.answer {
                StrideCard(title: String(localized: "Coach"), subtitle: nil) {
                    Text(answer.text)
                        .font(StrideFont.body(TypeScale.large))
                        .foregroundStyle(BrandColors.text.color)
                        .fixedSize(horizontal: false, vertical: true)
                    if !answer.removed.isEmpty {
                        Text(CoachText.removed(answer.removed.count))
                            .font(StrideFont.body(TypeScale.small))
                            .foregroundStyle(BrandColors.textMuted.color)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
            }
        }
    }

    private var subjects: some View {
        let subjects = CoachSubject.allCases.filter { subject in
            switch subject {
            case .activity: model.activityId != nil
            case .metric: model.metric != nil
            case .trend, .plan: true
            }
        }
        // One chip per row at every text size: the text wraps and grows with Dynamic Type instead of switching
        // layouts or truncating.
        return VStack(alignment: .leading, spacing: Spacing.step3) { subjectButtons(subjects) }
    }

    private func subjectButtons(_ subjects: [CoachSubject]) -> some View {
        ForEach(subjects, id: \.self) { subject in
            let selected = model.subject == subject
            Button {
                Task { await model.choose(subject) }
            } label: {
                Text(CoachText.subject(subject, metric: model.metric))
                    .fixedSize(horizontal: false, vertical: true)
                    .frame(maxWidth: .infinity, minHeight: Spacing.step10)
                    .contentShape(Capsule())
            }
            .buttonStyle(CoachChipStyle(selected: selected))
            .accessibilityAddTraits(selected ? .isSelected : [])
            .accessibilityIdentifier("coach.subject.\(subject.rawValue)")
        }
    }

    private var askButton: some View {
        Button {
            model.ask()
        } label: {
            HStack(spacing: Spacing.step3) {
                if model.asking {
                    ProgressView().tint(BrandColors.onAccent.color)
                }
                Text(CoachText.explain(model.subject))
            }
            .frame(maxWidth: .infinity)
        }
        .buttonStyle(.stridePrimary)
        .disabled(model.asking)
        .accessibilityIdentifier("coach.ask")
    }
}

/// Whether the user has allowed sending facts to Anthropic, with "Withdraw permission".
struct CoachConsentStatus: View {
    let model: CoachModel

    var body: some View {
        if model.hasConsent {
            VStack(alignment: .leading, spacing: Spacing.step2) {
                Text("You allowed Stride to send these facts to Anthropic.")
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(BrandColors.text.color)
                    .fixedSize(horizontal: false, vertical: true)
                Button(String(localized: "Withdraw permission")) {
                    model.withdrawConsent()
                }
                .buttonStyle(.strideOutlined)
                .accessibilityIdentifier("coach.withdraw")
            }
        }
    }
}

/// A subject chip: `onAccent` on the `accent` pill when selected, `accentText` in an outlined pill otherwise (the
/// colours of the primary and outlined buttons).
private struct CoachChipStyle: ButtonStyle {
    let selected: Bool

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
            .foregroundStyle(selected ? BrandColors.onAccent.color : BrandColors.accentText.color)
            .padding(.horizontal, Spacing.step5)
            .padding(.vertical, Spacing.step2)
            .background(selected ? BrandColors.accent.color : Color.clear, in: Capsule())
            .overlay {
                Capsule().strokeBorder(selected ? Color.clear : BrandColors.border.color, lineWidth: 1)
            }
            .opacity(configuration.isPressed ? 0.8 : 1)
    }
}
