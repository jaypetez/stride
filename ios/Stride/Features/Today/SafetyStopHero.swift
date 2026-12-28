import StrideEngine
import SwiftUI

/// The stop on a page other than Today, in Today's own words and with its way to answer again, so that all of them say
/// the same.
struct SafetyStopHero: View {
    /// Nil when only `messages` are known.
    let today: TodayPage?
    let messages: [String]
    /// Opens the check-in at a topic; without it the page has no button, and the answer is given on Today.
    var onCheckIn: ((CheckInTopic) -> Void)?

    var body: some View {
        let hero = today.map { TodayHeroContent($0) }
        let title = hero?.title ?? PlanAdaptText.checkInStopTitle
        Group {
            if let onCheckIn, let topic = Self.again(hero) {
                StrideHero(tone: .stop, tag: TodayText.tagStop, title: title) {
                    lines(hero)
                } actions: {
                    HeroButton(PlanAdaptText.checkInSubmit, isQuiet: true) { onCheckIn(topic) }
                        .accessibilityIdentifier(CheckInID.again)
                }
            } else {
                StrideHero(tone: .stop, tag: TodayText.tagStop, title: title) { lines(hero) }
            }
        }
        .accessibilityElement(children: .contain)
    }

    /// What Today's hero asks about again; nil when a new answer would change nothing.
    static func again(_ hero: TodayHeroContent?) -> CheckInTopic? {
        for case .checkInAgain(let topic) in hero?.actions ?? [] { return topic }
        return nil
    }

    @ViewBuilder private func lines(_ hero: TodayHeroContent?) -> some View {
        if let emergency = hero == nil ? PlanAdaptText.emergency : hero?.emergency {
            Text(emergency)
                .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
        }
        ForEach(hero?.lines ?? messages, id: \.self) { line in
            Text(line)
                .font(StrideFont.body(TypeScale.medium))
        }
    }
}
