import StrideEngine
import SwiftUI

/// The first page: the mark, what Stride is for, and that it stays private.
struct OnboardingWelcome: View {
    let onStart: () -> Void

    var body: some View {
        FloodlitPage(maxWidth: 480) {
            VStack(spacing: FloodlitSpacing.large) {
                Image("LaunchMark")
                    .resizable()
                    .scaledToFit()
                    // Not with the text size: at the largest it would be wider than an iPhone.
                    .frame(width: 144, height: 144)
                    .padding(.vertical, Spacing.step9)
                    .accessibilityHidden(true)
                Text(OnboardingText.welcomeTitle)
                    .font(StrideFont.body(TypeScale.xxLarge, weight: .semiBold))
                    .foregroundStyle(FloodlitColors.text.color)
                    .accessibilityAddTraits(.isHeader)
                OnboardingWords(text: OnboardingText.welcomeSubtitle, isMuted: true)
                StrideButton(OnboardingText.getStarted, action: onStart)
                    .accessibilityIdentifier(OnboardingID.next)
                YouHint(text: OnboardingText.noAccount)
                YouHint(text: YouText.privacyNote)
            }
            .multilineTextAlignment(.center)
            .frame(maxWidth: .infinity)
        }
    }
}

/// About you: the form You edits the profile with. The heart rates stay out of the way until asked for.
struct OnboardingAbout: View {
    let model: OnboardingModel

    @State private var asksHeartRates = false

    var body: some View {
        OnboardingTitle(title: OnboardingText.aboutTitle, subtitle: OnboardingText.aboutSubtitle)
        YouAboutFields(model: model.profile)
        if showsHeartRates {
            YouHeartRateFields(model: model.profile)
        } else {
            StrideButton(OnboardingText.addHeartRates, kind: .text) { asksHeartRates = true }
                .accessibilityIdentifier(OnboardingID.addHeartRates)
        }
    }

    /// Also when one is filled in or wrong: an error must not hide.
    private var showsHeartRates: Bool {
        let fields: [ProfileField] = [.maxHr, .restingHr, .thresholdHr]
        return asksHeartRates
            || fields.contains { !model.profile.form[$0].isEmpty || model.profile.error($0) != nil }
    }
}

/// Health check: the PAR-Q questions, and to see a professional first after any yes.
struct OnboardingHealthCheck: View {
    let model: OnboardingModel

    var body: some View {
        OnboardingTitle(title: OnboardingText.parqTitle, subtitle: OnboardingText.parqSubtitle)
        Group {
            ForEach(Array(model.questions.enumerated()), id: \.offset) { index, question in
                FloodlitCard {
                    OnboardingWords(text: question)
                    ChoiceChips(
                        [answer(true, index, question), answer(false, index, question)],
                        selected: model.parqAnswers[index], groupLabel: question,
                        onTap: { model.answer(index, yes: $0) })
                }
            }
            OnboardingGuidance(screening: model.screening)
            if model.questionsLeft > 0 {
                // Says why Continue waits: a missed question may be out of sight.
                OnboardingWords(text: OnboardingText.questionsLeft(model.questionsLeft), isMuted: true)
            }
        }
        .wholeWords(of: model.questions)
    }

    private func answer(_ yes: Bool, _ index: Int, _ question: String) -> SwitchSegment<Bool> {
        let label = yes ? OnboardingText.answerYes : OnboardingText.answerNo
        return SwitchSegment(
            value: yes, label: label, spoken: OnboardingText.parqAnswer(label, question: question),
            id: OnboardingID.parq(index, yes: yes))
    }
}

/// Before you start: the health disclaimer, which must be accepted.
struct OnboardingDisclaimer: View {
    let model: OnboardingModel

    var body: some View {
        OnboardingTitle(title: OnboardingText.disclaimerTitle)
        FloodlitCard { OnboardingWords(text: model.disclaimer) }
        ChecklistRow(OnboardingText.accept, isChecked: model.disclaimerAccepted) {
            model.disclaimerAccepted = $0
        }
        .accessibilityIdentifier(OnboardingID.accept)
    }
}

/// Where the runs come from. Nothing is connected or asked for yet.
struct OnboardingSources: View {
    let model: OnboardingModel

    var body: some View {
        OnboardingTitle(title: OnboardingText.sourceTitle, subtitle: OnboardingText.sourceSubtitle)
        VStack(spacing: FloodlitSpacing.medium) {
            ForEach(model.sources, id: \.self) { source in
                OnboardingSourceCard(source: source, isSelected: model.source == source) { model.source = source }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel(OnboardingText.sourceTitle)
    }
}

/// The goal race, or none: the form of You → Goal race.
struct OnboardingGoal: View {
    let model: OnboardingModel

    var body: some View {
        OnboardingTitle(title: OnboardingText.goalTitle, subtitle: OnboardingText.goalSubtitle)
        YouGoalFields(model: model.profile)
    }
}
