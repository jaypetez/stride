import StrideEngine
import SwiftUI

/// Form (TSB) with its band, and fitness and fatigue (Android `FormCard`).
struct TodayFormCardView: View {
    let form: TodayFormSummary
    /// A check-in holds or stops today: the number stays, but no words that invite to a hard session or a race.
    var held = false

    var body: some View {
        StrideCard(title: TodayText.form, subtitle: form.date.map { TodayText.formSubtitle(TodayDates.day($0)) }) {
            if let tsb = form.tsb {
                let label = form.band.flatMap(TodayText.band)
                HStack(alignment: .center, spacing: Spacing.step5) {
                    Text(tsb)
                        .font(StrideFont.display(TypeScale.display))
                        .foregroundStyle(TodayTone.band(form.band).color)
                    if let label {
                        TodayPill(text: label)
                    }
                }
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(
                    label.map { TodayText.formDescription(tsb, band: $0) } ?? TodayText.formDescription(tsb))
                if let description = TodayText.bandAdvice(form.band, held: held) {
                    TodayBody(text: description, muted: true)
                }
                TodayTiles {
                    StatTile(
                        label: TodayText.fitnessLabel, value: form.ctl ?? TodayLayout.missing,
                        unit: TodayText.fitnessUnit, caption: TodayText.fitnessCaption, icon: .heartbeat)
                    StatTile(
                        label: TodayText.fatigueLabel, value: form.atl ?? TodayLayout.missing,
                        unit: TodayText.fatigueUnit, caption: TodayText.fatigueCaption, icon: .fire)
                }
            } else {
                TodayBody(text: TodayText.formNotEnough)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(TodayID.form)
    }
}

/// Readiness from resting HR, form and workload, with its reasons (Android `ReadinessCard`).
struct TodayReadinessCardView: View {
    let readiness: TodayReadinessSummary

    var body: some View {
        let label = TodayText.readinessLevel(readiness.level)
        StrideCard(title: TodayText.readiness, subtitle: TodayText.readinessSubtitle) {
            HStack(alignment: .center, spacing: Spacing.step5) {
                HStack(alignment: .lastTextBaseline, spacing: Spacing.step1) {
                    Text(verbatim: "\(readiness.score)")
                        .font(StrideFont.display(TypeScale.display))
                        .foregroundStyle(TodayTone.readiness(readiness.level).color)
                    Text(TodayText.readinessOutOf)
                        .font(StrideFont.body(TypeScale.large, weight: .semiBold))
                        .foregroundStyle(BrandColors.textMuted.color)
                }
                TodayPill(text: label)
            }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(TodayText.readinessDescription(readiness.score, level: label))
            VStack(alignment: .leading, spacing: Spacing.step2) {
                ForEach(readiness.reasons, id: \.self) { reason in
                    TodayBody(text: TodayText.bullet(reason))
                }
            }
            if readiness.level == "LOW" {
                TodayBody(text: TodayText.readinessLowNote, small: true, tone: BrandColors.dangerText)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(TodayID.readiness)
    }
}

/// The next workout with its targets and why (Android `NextWorkoutCard`).
struct TodayWorkoutCardView: View {
    let workout: TodayWorkoutSummary

    var body: some View {
        StrideCard(title: TodayText.nextWorkout, subtitle: workout.typeName) {
            Text(workout.title)
                .font(StrideFont.body(TypeScale.xLarge, weight: .semiBold))
                .foregroundStyle(BrandColors.text.color)
                .fixedSize(horizontal: false, vertical: true)
            TodayBody(text: workout.details)
            if !workout.targets.isEmpty {
                TodayValues(
                    values: workout.targets.map { target in
                        TodayValue(
                            label: TodayText.target(target.kind),
                            value: target.kind == "hr" ? TodayText.zone(target.value) : target.value)
                    })
            }
            TodayBody(text: TodayText.why(workout.rationale), small: true, muted: true)
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(TodayID.nextWorkout)
    }
}

/// The last run: when, what, and its distance, time, pace and load (Android `LastRunCard`). Tapping opens it.
struct TodayLastRunCardView: View {
    let run: TodayLastRunSummary

    var body: some View {
        let when = TodayDates.dayTime(epochSec: run.startEpochSec, zone: run.timeZone)
        StrideCard(title: TodayText.lastRun, subtitle: "\(when) · \(run.name)") {
            TodayValues(
                values: [
                    TodayValue(label: TodayText.distance, value: run.distance),
                    TodayValue(label: TodayText.time, value: run.time),
                    TodayValue(label: TodayText.pace, value: run.pace),
                ] + (run.load.map { [TodayValue(label: TodayText.load, value: $0)] } ?? []))
        }
        .contentShape(Rectangle())
    }
}

/// A label over a value (Android `LabelledValue`).
struct TodayValue: Hashable {
    let label: String
    let value: String
}

/// Labelled values in a row, or stacked at the accessibility text sizes.
struct TodayValues: View {
    let values: [TodayValue]
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        let layout =
            dynamicTypeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: Spacing.step3))
            : AnyLayout(HStackLayout(alignment: .top, spacing: Spacing.step5))
        layout {
            ForEach(values, id: \.self) { item in
                VStack(alignment: .leading, spacing: Spacing.step1) {
                    Text(item.label)
                        .font(StrideFont.body(TypeScale.xSmall, weight: .semiBold))
                        .foregroundStyle(BrandColors.textMuted.color)
                    Text(item.value)
                        .font(StrideFont.body(TypeScale.large, weight: .semiBold))
                        .foregroundStyle(BrandColors.text.color)
                }
            }
        }
        // One element for the row: small separate nodes fail the audit's hit-area check.
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(values.map { "\($0.label) \($0.value)" }.joined(separator: ", "))
    }
}

/// Two stat tiles side by side, or stacked at the accessibility text sizes.
struct TodayTiles<Content: View>: View {
    @ViewBuilder let content: Content
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        let layout =
            dynamicTypeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: Spacing.step4))
            : AnyLayout(HStackLayout(alignment: .top, spacing: Spacing.step4))
        layout { content }
    }
}

/// Body text that wraps instead of clipping.
struct TodayBody: View {
    let text: String
    var small = false
    var muted = false
    var tone: ColorToken?

    var body: some View {
        Text(text)
            .font(StrideFont.body(small ? TypeScale.small : TypeScale.medium))
            .foregroundStyle((tone ?? (muted ? BrandColors.textMuted : BrandColors.text)).color)
            .fixedSize(horizontal: false, vertical: true)
    }
}

/// A status word on a raised pill (Android `StatusPill`): body text colour, so it reads at 4.5:1.
struct TodayPill: View {
    let text: String

    var body: some View {
        Text(text)
            .font(StrideFont.body(TypeScale.small, weight: .semiBold))
            .foregroundStyle(BrandColors.text.color)
            .padding(.horizontal, Spacing.step4)
            .padding(.vertical, Spacing.step2)
            .background(BrandColors.surfaceRaised.color, in: Capsule())
    }
}

/// The text colours that carry a band or a readiness level: each meets 4.5:1 on the card surface.
enum TodayTone {
    static func band(_ band: String?) -> ColorToken {
        switch band {
        case "FRESH": BrandColors.accentText
        case "PRODUCTIVE": BrandColors.accent2Text
        case "OVERREACHING": BrandColors.dangerText
        default: BrandColors.text
        }
    }

    static func readiness(_ level: String) -> ColorToken {
        switch level {
        case "HIGH": BrandColors.accent2Text
        case "MODERATE": BrandColors.warnText
        case "LOW": BrandColors.dangerText
        default: BrandColors.textMuted
        }
    }
}

extension TodayLayout {
    /// A value that is not there.
    static let missing = "–"
}
