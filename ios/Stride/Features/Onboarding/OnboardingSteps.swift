import StrideEngine
import SwiftUI

/// Welcome: what Stride is, that it is private, and how long setup takes.
struct WelcomeStep: View {
    var body: some View {
        StrideIcon.personSimpleRunFill.image
            .resizable()
            .scaledToFit()
            .frame(width: Spacing.step11, height: Spacing.step11)
            .foregroundStyle(BrandColors.accentText.color)
            .accessibilityHidden(true)
        StepTitle(
            title: String(localized: "Welcome to Stride"),
            subtitle: String(
                localized: "onboarding.welcome.subtitle",
                defaultValue: """
                    Your running data, understood. Stride computes your training load, fitness, form and zones on \
                    this device from your own Garmin data.
                    """)
        )
        StrideCard(title: String(localized: "Private by design")) {
            BodyText(
                String(
                    localized: "onboarding.privacy",
                    defaultValue: """
                        Your data never leaves this device except to Garmin, and to Anthropic only if you enable \
                        the coach.
                        """))
            BodyText(String(localized: "There is no Stride account and no server."))
        }
        BodyText(
            String(localized: "Setup takes about two minutes: a short profile, a health check and a disclaimer."),
            muted: true)
    }
}

/// About you: the profile form.
struct ProfileStep: View {
    @Bindable var model: OnboardingModel

    var body: some View {
        StepTitle(
            title: String(localized: "About you"),
            subtitle: String(
                localized: "Stride uses this to set your heart-rate zones and training load. It stays on this device.")
        )
        ProfileFormView(model: model)
    }
}

/// Health check: the PAR-Q questions with Yes / No, and see-a-professional guidance after any "yes".
struct ParqStep: View {
    @Bindable var model: OnboardingModel

    var body: some View {
        StepTitle(
            title: String(localized: "Health check"),
            subtitle: String(localized: "Answer each question honestly (PAR-Q). Your answers stay on this device.")
        )
        ForEach(Array(model.questions.enumerated()), id: \.offset) { index, question in
            StrideCard {
                BodyText(question)
                ChoiceRow {
                    answer(index, question: question, yes: true)
                    answer(index, question: question, yes: false)
                }
            }
        }
        let screening = model.screening
        let flags = screening.healthFlags.joined(separator: ", ")
        if !screening.cleared {
            StrideCard(title: String(localized: "See a professional first")) {
                BodyText(
                    String(
                        localized: "onboarding.parq.guidance",
                        defaultValue: """
                            You answered yes to at least one question. Please talk to a doctor or another qualified \
                            health professional before you start training or make it harder. You can still use \
                            Stride to look at your data.
                            """))
                Text(String(localized: "You flagged: \(flags)."))
                    .font(StrideFont.body(TypeScale.medium))
                    .foregroundStyle(BrandColors.dangerText.color)
            }
        }
    }

    private func answer(_ index: Int, question: String, yes: Bool) -> some View {
        let label = yes ? String(localized: "Yes") : String(localized: "No")
        return ChoiceChip(
            label: label,
            isSelected: model.parqAnswers[index] == yes,
            // VoiceOver reads the answer with its question, not a bare "Yes" (Android AUD-035).
            accessibilityLabel: String(localized: "\(label): \(question)"),
            identifier: OnboardingID.parq(index, yes: yes)
        ) {
            model.answer(index, yes: yes)
        }
    }
}

/// Before you start: the health disclaimer, accepted with a switch.
struct DisclaimerStep: View {
    @Bindable var model: OnboardingModel

    var body: some View {
        StepTitle(title: String(localized: "Before you start"))
        StrideCard {
            Text(model.disclaimer)
                .font(StrideFont.body(TypeScale.large))
                .foregroundStyle(BrandColors.text.color)
        }
        Toggle(isOn: $model.disclaimerAccepted) {
            BodyText(String(localized: "I have read and accept this"))
        }
        .tint(BrandColors.accentText.color)
        .frame(minHeight: Spacing.step10)
        .accessibilityIdentifier(OnboardingID.disclaimer)
    }
}

/// You're all set: where the runs come from, Garmin or the demo.
struct FinishStep: View {
    @Bindable var model: OnboardingModel
    let onChoose: @MainActor (OnboardingDestination) -> Void

    var body: some View {
        StrideIcon.trophy.image
            .resizable()
            .scaledToFit()
            .frame(width: Spacing.step11, height: Spacing.step11)
            .foregroundStyle(BrandColors.accentText.color)
            .accessibilityHidden(true)
        StepTitle(title: title, subtitle: String(localized: "Where should your runs come from?"))
        StrideCard(
            title: String(localized: "Connect Garmin"),
            subtitle: String(
                localized: "Use your own Garmin Personal API key. Runs and health data sync to this device.")
        ) {
            Button(String(localized: "Connect Garmin")) { onChoose(.connectGarmin) }
                .buttonStyle(.stridePrimary)
                .frame(maxWidth: .infinity)
                .accessibilityIdentifier(OnboardingID.connectGarmin)
        }
        .disabled(model.working)
        StrideCard(
            title: String(localized: "Try the demo"),
            subtitle: String(
                localized: "Explore Stride with synthetic runs. You can connect Garmin later in You → Garmin.")
        ) {
            Button(String(localized: "Try demo")) { onChoose(.demo) }
                .buttonStyle(.strideOutlined)
                .frame(maxWidth: .infinity)
                .accessibilityIdentifier(OnboardingID.tryDemo)
        }
        .disabled(model.working)
        if model.working {
            ProgressView()
                .frame(maxWidth: .infinity)
        }
        if model.finishFailed {
            FieldError(message: String(localized: "Couldn't finish setting up. Please try again."))
        }
    }

    private var title: String {
        let name = model.profile.name.trimmingCharacters(in: .whitespacesAndNewlines)
        return name.isEmpty ? String(localized: "You're all set") : String(localized: "You're all set, \(name)")
    }
}

/// Body text in the text colour, or muted.
struct BodyText: View {
    let text: String
    var muted = false

    init(_ text: String, muted: Bool = false) {
        self.text = text
        self.muted = muted
    }

    var body: some View {
        Text(text)
            .font(StrideFont.body(TypeScale.medium))
            .foregroundStyle((muted ? BrandColors.textMuted : BrandColors.text).color)
            .frame(maxWidth: .infinity, alignment: .leading)
    }
}
