import StrideEngine
import SwiftUI

/// The three questions of the morning self-report (Android `FeelQuestion`).
enum FeelQuestion: String, CaseIterable, Sendable {
    case energy, soreness, stress

    /// More energy is good; more soreness or stress is not. The word beside the bars says the same.
    func tone(_ answer: Int) -> StrideTone {
        switch self == .energy ? answer : 6 - answer {
        case ...1: .critical
        case 2: .caution
        default: .positive
        }
    }

    func answer(in feel: SelfReport) -> Int {
        switch self {
        case .energy: feel.energy
        case .soreness: feel.soreness
        case .stress: feel.stress
        }
    }
}

/// The 10-second self-report: three rows of five leaning bars. It saves by itself, once when the third question is
/// answered and then on every change (Android `SelfReportForm`).
struct FeelForm: View {
    /// Today's stored answers; nil before.
    let feel: SelfReport?
    /// The sheet around this has something else that was not sent.
    var keepsSheet = false
    let onSave: (_ energy: Int, _ soreness: Int, _ stress: Int) -> Void
    @State private var picked: [FeelQuestion: Int] = [:]
    @State private var taps = 0
    @State private var saves = 0

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.large) {
            ForEach(FeelQuestion.allCases, id: \.self) { question in
                FeelScale(question: question, answer: answer(question) ?? 0) { pick(question, $0) }
            }
        }
        .strideHaptic(.tick, trigger: taps)
        .strideHaptic(.confirm, trigger: saves)
        // In a sheet, a swipe must not throw away the first answers; Close still does.
        .interactiveDismissDisabled(keepsSheet || Self.isUnfinished(picked, feel: feel))
    }

    /// Something was picked, and it saves only once the other questions are answered too.
    nonisolated static func isUnfinished(_ picked: [FeelQuestion: Int], feel: SelfReport?) -> Bool {
        !picked.isEmpty && feel == nil && picked.count < FeelQuestion.allCases.count
    }

    private func answer(_ question: FeelQuestion) -> Int? {
        picked[question] ?? feel.map { question.answer(in: $0) }
    }

    private func pick(_ question: FeelQuestion, _ answer: Int) {
        picked[question] = answer
        guard let energy = self.answer(.energy), let soreness = self.answer(.soreness),
            let stress = self.answer(.stress)
        else {
            taps += 1
            return
        }
        saves += 1
        onSave(energy, soreness, stress)
    }
}

/// One question: its label, the word for the answer, and five bars that fill up to it.
private struct FeelScale: View {
    let question: FeelQuestion
    /// 0: not answered yet.
    let answer: Int
    let onAnswer: (Int) -> Void

    @Environment(\.strideMotion) private var motion

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.xSmall) {
            // The bars below say the same, one by one.
            SideBySide(alignment: .center) {
                Text(CheckInText.label(question))
                    .font(StrideFont.body(TypeScale.medium))
                    .frame(maxWidth: .infinity, alignment: .leading)
                Text(answer > 0 ? CheckInText.word(question, answer) : CheckInText.feelTap)
                    .font(StrideFont.body(TypeScale.small, weight: .semiBold))
                    .foregroundStyle((answer > 0 ? question.tone(answer).textColor : FloodlitColors.textMuted).color)
            }
            .accessibilityHidden(true)
            HStack(alignment: .bottom, spacing: FloodlitSpacing.xSmall) {
                ForEach(1...5, id: \.self) { bar($0) }
            }
            .accessibilityElement(children: .contain)
            .accessibilityLabel(CheckInText.label(question))
        }
    }

    private func bar(_ step: Int) -> some View {
        Button {
            onAnswer(step)
        } label: {
            LeanShape()
                .fill((step <= answer ? question.tone(answer).markColor : FloodlitColors.control).color)
                .frame(height: CGFloat(10 + 6 * step))
                .frame(maxWidth: .infinity, minHeight: Spacing.step10, alignment: .bottom)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .animation(motion.effects, value: answer)
        .accessibilityLabel(CheckInText.feelAnswer(question, step))
        .accessibilityAddTraits(step == answer ? .isSelected : [])
        .accessibilityIdentifier(CheckInID.feel(question, step))
    }
}

/// Today's card: the questions until they are answered, then one line with a way to change it (Android `FeelCard`).
struct FeelCard: View {
    let feel: SelfReport?
    var failed = false
    let onSave: (_ energy: Int, _ soreness: Int, _ stress: Int) -> Void
    /// Removes today's answers; nil offers no way to.
    var onRemove: (() -> Void)?
    @State private var isEditing = false

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
            if let feel, !isEditing {
                FloodlitCard(title: CheckInText.feelAnswered) {
                    CheckInLine(CheckInText.feelSummary(feel), isQuiet: true)
                    StrideButton(CheckInText.feelChange, kind: .text) { isEditing = true }
                        .accessibilityIdentifier(TodayID.feelChange)
                    if let onRemove {
                        StrideButton(CheckInText.feelRemove, kind: .text, action: onRemove)
                            .accessibilityIdentifier(TodayID.feelRemove)
                    }
                }
            } else {
                FloodlitCard(title: CheckInText.feelTitle, subtitle: CheckInText.feelIntro) {
                    // Every tap saves; only the button below ends the change.
                    FeelForm(feel: feel, onSave: onSave)
                    if feel != nil {
                        StrideButton(CheckInText.feelKeep, kind: .text) { isEditing = false }
                    }
                }
            }
            if failed {
                CheckInProblem(CheckInText.feelFailed)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(TodayID.feel)
    }
}
