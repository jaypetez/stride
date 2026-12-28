import SwiftUI

/// Something on the page that opens its run: one button for VoiceOver, with `spoken` as its label.
private struct OpensRun<Face: View>: View {
    let activityId: Int64
    let spoken: String
    let id: String
    @ViewBuilder let face: Face

    var body: some View {
        NavigationLink(value: Route.activityDetail(activityId: activityId)) {
            face
                .contentShape(Rectangle())
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(spoken)
                .accessibilityHint(RacesText.opensRun)
                .accessibilityAddTraits(.isButton)
        }
        .buttonStyle(.floodlitPress)
        .accessibilityIdentifier(id)
    }
}

/// The record set last (Android `LatestRecord`): the page's hero.
struct RacesLatestRecord: View {
    let record: RacesRecordModel

    var body: some View {
        OpensRun(activityId: record.activityId, spoken: spoken, id: RacesID.record(record.id)) {
            StrideHero(
                tag: record.isNew ? RacesText.newRecord : RacesText.latestRecord, title: record.distance,
                supporting: record.source, number: HeroNumber(value: record.time, size: .display)
            ) {
                if let improvement = record.improvement {
                    Text(improvement)
                        .font(StrideFont.body(TypeScale.small, weight: .semiBold))
                        .multilineTextAlignment(.leading)
                }
            } trailing: {
                GlyphImage(.brand(.trophy), size: 32)
            }
        }
    }

    private var spoken: String {
        record.isNew ? record.spoken : "\(RacesText.latestRecord), \(record.spoken)"
    }
}

/// The other records two by two, a last one alone over the whole width; under each other at the accessibility text
/// sizes.
struct RacesRecordTiles: View {
    let records: [RacesRecordModel]

    var body: some View {
        VStack(spacing: FloodlitSpacing.medium) {
            ForEach(Array(stride(from: 0, to: records.count, by: 2)), id: \.self) { start in
                SideBySide {
                    ForEach(records[start..<min(start + 2, records.count)]) { record in
                        RacesRecordTile(record: record)
                    }
                }
            }
        }
    }
}

/// One distance and its best time (Android `RecordBadge`).
struct RacesRecordTile: View {
    let record: RacesRecordModel

    var body: some View {
        OpensRun(activityId: record.activityId, spoken: record.spoken, id: RacesID.record(record.id)) {
            VStack(alignment: .leading, spacing: FloodlitSpacing.xSmall) {
                HStack(spacing: FloodlitSpacing.small) {
                    GlyphImage(.brand(.medal), size: 20)
                        .foregroundStyle(StrideTone.positive.markColor.color)
                    Text(record.distance)
                        .font(StrideFont.body(TypeScale.small, weight: .semiBold))
                        .foregroundStyle(FloodlitColors.text.color)
                }
                HeroNumber(value: record.time, size: .metric, animatesChanges: false)
                Text(record.date)
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(FloodlitColors.textMuted.color)
                if record.isNew {
                    LeanTag(text: RacesText.newRecord)
                } else {
                    Text(record.how)
                        .font(StrideFont.body(TypeScale.small))
                        .foregroundStyle(FloodlitColors.textMuted.color)
                }
            }
            .multilineTextAlignment(.leading)
            .padding(FloodlitSpacing.large)
            .frame(maxWidth: .infinity, alignment: .leading)
            .ownHeight()
            .rowHeight()
            .background(FloodlitColors.surface.color, in: RoundedRectangle(cornerRadius: FloodlitRadius.large))
        }
    }
}

/// "Was this a race?" about one run (Android `ConfirmCard`); answering brings the next one.
struct RacesConfirmCard: View {
    let run: RacesRunModel
    let onAnswer: (Int64, RacesVerdict?) -> Void

    var body: some View {
        FloodlitCard {
            RacesRunSummary(run: run, showsReasons: true)
            FlowRows(spacing: FloodlitSpacing.small) {
                AnswerButton(title: RacesText.isRace, kind: .primary, name: run.name) {
                    onAnswer(run.id, .confirmed)
                }
                .accessibilityIdentifier(RacesID.confirmYes)
                AnswerButton(title: RacesText.notRace, kind: .tonal, name: run.name) {
                    onAnswer(run.id, .rejected)
                }
                .accessibilityIdentifier(RacesID.confirmNo)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(RacesID.confirm)
    }
}

/// One race, or a run the user said was none (Android `RaceCard`); either answer can be taken back.
struct RacesRunCard: View {
    let run: RacesRunModel
    let onAnswer: (Int64, RacesVerdict?) -> Void

    var body: some View {
        FloodlitCard {
            RacesRunSummary(run: run)
            SideBySide(alignment: .center, spacing: FloodlitSpacing.small) {
                Text(run.verdict)
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(FloodlitColors.textMuted.color)
                    .frame(maxWidth: .infinity, alignment: .leading)
                AnswerButton(
                    title: run.isDecided ? RacesText.undo : RacesText.notRace, kind: .text, name: run.name
                ) {
                    onAnswer(run.id, run.isDecided ? nil : .rejected)
                }
                .accessibilityIdentifier(RacesID.action(run.id))
            }
        }
    }
}

/// An answer about the run `name`, which VoiceOver adds: the page has the same button many times.
private struct AnswerButton: View {
    let title: String
    let kind: StrideButtonKind
    let name: String
    let action: () -> Void

    var body: some View {
        Button(title, action: action)
            .buttonStyle(.floodlit(kind))
            .accessibilityLabel(RacesText.about(name, title))
    }
}

/// A run's name, day and figures, which open it; its card has other buttons under them.
private struct RacesRunSummary: View {
    let run: RacesRunModel
    var showsReasons = false

    var body: some View {
        OpensRun(activityId: run.id, spoken: spoken, id: RacesID.race(run.id)) {
            VStack(alignment: .leading, spacing: FloodlitSpacing.medium) {
                VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
                    Text(run.name)
                        .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                        .foregroundStyle(FloodlitColors.text.color)
                    Text(run.day)
                        .font(StrideFont.body(TypeScale.small))
                        .foregroundStyle(FloodlitColors.textMuted.color)
                }
                StatRow(run.stats)
                if showsReasons, !run.reasons.isEmpty {
                    VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
                        ForEach(run.reasons, id: \.self) { reason in
                            Text("• \(reason)")
                                .font(StrideFont.body(TypeScale.small))
                                .foregroundStyle(FloodlitColors.textMuted.color)
                        }
                    }
                }
            }
            .multilineTextAlignment(.leading)
            .frame(maxWidth: .infinity, alignment: .leading)
            .ownHeight()
        }
    }

    private var spoken: String {
        ([run.spoken] + (showsReasons ? run.reasons : [])).joined(separator: ", ")
    }
}
