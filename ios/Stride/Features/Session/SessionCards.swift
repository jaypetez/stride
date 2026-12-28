import StrideEngine
import SwiftUI

/// The session as the page's one hero.
struct SessionHero: View {
    let hero: SessionHeroContent
    let actions: SessionActions

    var body: some View {
        Group {
            if hero.run == nil, !hero.marks {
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
                    buttons
                }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(SessionID.hero)
    }

    private var number: HeroNumber? {
        hero.number.map { HeroNumber(value: $0, unit: hero.unit) }
    }

    @ViewBuilder private var details: some View {
        if !hero.steps.isEmpty {
            StepBars(
                steps: hero.steps.map { step in
                    Stride.StepBar(
                        label: step.zone ?? "", seconds: step.weight, intensity: step.intensity,
                        color: step.isWork ? hero.tone.accent : nil)
                },
                summary: hero.details.isEmpty ? hero.title : hero.details, height: 72)
        }
        if hero.struck != nil || hero.change != nil {
            VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
                if let struck = hero.struck {
                    Text(UnitText.unbroken(struck))
                        .font(StrideFont.body(TypeScale.small))
                        .strikethrough()
                        .foregroundStyle(FloodlitColors.onHeroMuted.color)
                        // The line through it says that it was planned, so VoiceOver does too.
                        .accessibilityLabel(SessionText.planned(struck))
                }
                if let change = hero.change {
                    Text(change)
                        .font(StrideFont.body(TypeScale.small))
                }
            }
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(SessionID.change)
        }
    }

    @ViewBuilder private var buttons: some View {
        if let run = hero.run {
            NavigationLink(SessionText.openRun, value: Route.activityDetail(activityId: run))
                .buttonStyle(.floodlit(.hero))
                .accessibilityIdentifier(SessionID.run)
        } else {
            HeroButton(SessionText.markDone, icon: .system("checkmark")) { actions.onMark(.done) }
                .accessibilityIdentifier(SessionID.done)
            HeroButton(SessionText.skip, isQuiet: true) { actions.onMark(.skipped) }
                .accessibilityIdentifier(SessionID.skip)
        }
    }
}

/// Move or shorten it; send to Apple Watch while the run is still to come; skip a session ahead; clear a mark.
struct SessionSecondActions: View {
    let model: SessionPage.Model
    let watch: SessionWatch?
    let actions: SessionActions
    let context: PlanContext
    @State private var isSending = false

    private var canMove: Bool { model.allows(.move) }
    private var canShorten: Bool { model.allows(.shorten) }

    var body: some View {
        if watch != nil || model.skipsAhead || model.canClear || canMove || canShorten {
            FlowRows(spacing: FloodlitSpacing.small) {
                if canMove {
                    StrideButton(PlanEditText.move, icon: .brand(.calendar), kind: .tonal) { actions.onEdit(.move) }
                        .accessibilityIdentifier(PlanEditID.sessionMove)
                }
                if canShorten {
                    StrideButton(PlanEditText.shorten, icon: .system("timer"), kind: .tonal) {
                        actions.onEdit(.shorten)
                    }
                    .accessibilityIdentifier(PlanEditID.sessionShorten)
                }
                if let watch {
                    StrideButton(WatchText.send, icon: .system("applewatch"), kind: .tonal) { isSending = true }
                        .accessibilityIdentifier(SessionID.watch)
                        .watchSend(
                            planId: watch.planId, revision: watch.revision, today: watch.today, open: $isSending,
                            context: context)
                }
                if model.skipsAhead {
                    StrideButton(SessionText.skip, kind: .tonal) { actions.onMark(.skipped) }
                        .accessibilityIdentifier(SessionID.skip)
                }
                if model.canClear {
                    StrideButton(SessionText.clear, kind: .tonal) { actions.onMark(.unlink) }
                        .accessibilityIdentifier(SessionID.clear)
                }
            }
        }
    }
}

/// The steps in order; a repeated group sits in its own panel under "3 times".
struct SessionStepsCard: View {
    let steps: [SessionStepModel]

    var body: some View {
        FloodlitCard(title: SessionText.steps) {
            ForEach(steps.indices, id: \.self) { index in
                let step = steps[index]
                if step.repeat > 1 {
                    VStack(alignment: .leading, spacing: FloodlitSpacing.medium) {
                        LeanTag(
                            text: SessionText.times(step.repeat), fill: FloodlitColors.track, ink: FloodlitColors.text)
                        parts(step)
                    }
                    .padding(FloodlitSpacing.medium)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(
                        FloodlitColors.control.color, in: RoundedRectangle(cornerRadius: FloodlitRadius.large)
                    )
                    .accessibilityElement(children: .contain)
                } else {
                    parts(step)
                        .padding(.horizontal, FloodlitSpacing.medium)
                }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(SessionID.steps)
    }

    private func parts(_ step: SessionStepModel) -> some View {
        ForEach(step.parts.indices, id: \.self) { SessionStepRow(part: step.parts[$0]) }
    }
}

/// "2 km, comfortably hard, 4:20–4:12/km", with the effort's colour as a leaning mark. One VoiceOver stop.
struct SessionStepRow: View {
    let part: SessionStepPart

    var body: some View {
        HStack(alignment: .center, spacing: FloodlitSpacing.medium) {
            LeanShape()
                // Recovery has no colour of its own; the outline still shows on the panel of a repeat.
                .fill((ChartColors.routeBands[part.zone] ?? FloodlitColors.outline).color)
                .frame(width: 14, height: 36)
                .accessibilityHidden(true)
            SideBySide(alignment: .center) {
                VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
                    UnitText(part.amountText)
                        .font(StrideFont.body(TypeScale.large, weight: .semiBold))
                    UnitText(SessionText.step(part.name, effort: part.effort))
                        .font(StrideFont.body(TypeScale.small))
                        .foregroundStyle(FloodlitColors.textMuted.color)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                if let pace = part.paceText {
                    UnitText(pace)
                        .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                }
            }
        }
        .ownHeight()
        .accessibilityElement(children: .combine)
    }
}

/// What the session is for, and why it is this one when that needs saying.
struct SessionWhyCard: View {
    let purpose: String
    let reason: String?

    var body: some View {
        FloodlitCard(title: SessionText.why) {
            UnitText(purpose)
                .font(StrideFont.body(TypeScale.medium))
            if let reason {
                UnitText(reason)
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(FloodlitColors.textMuted.color)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(SessionID.why)
    }
}
