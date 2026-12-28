import StrideEngine
import SwiftUI

/// Today's one answer, as the screen's one hero.
struct TodayHero: View {
    let hero: TodayHeroContent
    let actions: TodayActions
    let onAdjust: () -> Void

    var body: some View {
        Group {
            if hero.actions.isEmpty {
                StrideHero(
                    tone: hero.tone, tag: hero.tag, title: hero.title, supporting: hero.supporting, number: number
                ) {
                    details
                }
            } else {
                StrideHero(
                    tone: hero.tone, tag: hero.tag, title: hero.title, supporting: hero.supporting, number: number
                ) {
                    details
                } actions: {
                    ForEach(hero.actions, id: \.self) { button($0) }
                }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(TodayID.session)
    }

    private var number: HeroNumber? {
        hero.number.map { HeroNumber(value: $0, unit: hero.unit) }
    }

    @ViewBuilder private var details: some View {
        if let emergency = hero.emergency {
            Text(emergency)
                .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
        }
        if !hero.steps.isEmpty {
            StepBars(steps: hero.steps.map(bar), summary: hero.details ?? hero.title)
                // The line below says the same in words.
                .accessibilityHidden(hero.details != nil)
        }
        if let text = hero.details {
            quiet(text)
        }
        if hero.struck != nil || hero.change != nil {
            VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
                if let struck = hero.struck {
                    quiet(struck)
                        .strikethrough()
                        // The line through it says that it was planned, so VoiceOver does too.
                        .accessibilityLabel(TodayText.planned(struck))
                }
                if let change = hero.change {
                    Text(change)
                        .font(StrideFont.body(TypeScale.small))
                }
            }
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(TodayID.change)
        }
        ForEach(hero.lines, id: \.self) { line in
            if hero.tone == .stop {
                Text(line)
                    .font(StrideFont.body(TypeScale.medium))
            } else {
                quiet(line)
            }
        }
    }

    private func quiet(_ text: String) -> some View {
        Text(UnitText.unbroken(text))
            .font(StrideFont.body(TypeScale.small))
            .foregroundStyle(FloodlitColors.onHeroMuted.color)
            .accessibilityLabel(text)
    }

    private func bar(_ step: TodayStep) -> Stride.StepBar {
        Stride.StepBar(
            label: step.zone ?? "", seconds: step.weight, intensity: step.intensity,
            color: step.isWork ? hero.tone.accent : nil)
    }

    /// The first button is the main one, except on a calm or a stopped day, which asks for nothing.
    private func button(_ action: TodayHeroContent.Action) -> some View {
        let isQuiet = action != hero.actions.first || ![.go, .caution].contains(hero.tone)
        return Group {
            switch action {
            case .openRun(let id):
                NavigationLink(TodayText.openRun, value: Route.activityDetail(activityId: id))
                    .buttonStyle(.floodlit(.hero))
                    .accessibilityIdentifier(TodayID.openRun)
            case .openSession(let date, let index):
                if let page = BuiltPage.session(date: date, index: index) {
                    NavigationLink(TodayText.openSession, value: page)
                        .buttonStyle(.floodlit(isQuiet ? .heroQuiet : .hero))
                        .accessibilityIdentifier(TodayID.openSession)
                }
            case .adjust:
                HeroButton(TodayText.adjust, isQuiet: isQuiet, action: onAdjust)
                    .accessibilityIdentifier(TodayID.adjust)
            case .openPlan:
                HeroButton(TodayText.openPlan, isQuiet: true, action: actions.onOpenPlan)
                    .accessibilityIdentifier(TodayID.plan)
            case .replaced(let did):
                HeroButton(did ? TodayText.replacedYes : TodayText.replacedNo, isQuiet: !did) {
                    actions.onReplaced(did)
                }
                .accessibilityIdentifier(did ? TodayID.replacedYes : TodayID.replacedNo)
            case .checkInAgain(let topic):
                HeroButton(PlanAdaptText.checkInSubmit, isQuiet: true) { actions.hold.onCheckIn(topic) }
                    .accessibilityIdentifier(CheckInID.again)
            }
        }
    }
}
