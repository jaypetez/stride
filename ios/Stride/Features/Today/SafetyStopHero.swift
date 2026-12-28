import SwiftUI

/// The stop on a page other than Today, in Today's own words, so that the two say the same. It offers nothing: the
/// answer is changed on Today.
struct SafetyStopHero: View {
    /// Nil when only `messages` are known.
    let today: TodayPage?
    let messages: [String]

    var body: some View {
        let hero = today.map { TodayHeroContent($0) }
        StrideHero(tone: .stop, tag: TodayText.tagStop, title: hero?.title ?? PlanAdaptText.checkInStopTitle) {
            if let emergency = hero == nil ? PlanAdaptText.emergency : hero?.emergency {
                Text(emergency)
                    .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
            }
            ForEach(hero?.lines ?? messages, id: \.self) { line in
                Text(line)
                    .font(StrideFont.body(TypeScale.medium))
            }
        }
        .accessibilityElement(children: .contain)
    }
}
