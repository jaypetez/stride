import SwiftUI

/// One personal record (Android `RecordRow`): the medal (a trophy when new), the distance, where the time came from,
/// the improvement and the earlier records, then the time and the "New PR" pill. VoiceOver reads it as one element
/// that opens the run.
struct RacesRecordRow: View {
    let record: RacesRecordRowModel
    @ScaledMetric(relativeTo: .body) private var artSize: CGFloat = Spacing.step9

    var body: some View {
        HStack(alignment: .center, spacing: Spacing.step4) {
            (record.isNew ? StrideArt.trophy : StrideArt.sportsMedal).image
                .frame(width: artSize, height: artSize)
            VStack(alignment: .leading, spacing: Spacing.step1) {
                Text(record.distance)
                    .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                    .foregroundStyle(BrandColors.text.color)
                Text(record.source)
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(BrandColors.textMuted.color)
                if let improvement = record.improvement {
                    Text(improvement)
                        .font(StrideFont.body(TypeScale.small))
                        .foregroundStyle(BrandColors.accentText.color)
                }
                ForEach(record.history, id: \.self) { earlier in
                    Text(earlier)
                        .font(StrideFont.body(TypeScale.xSmall))
                        .foregroundStyle(BrandColors.textMuted.color)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            VStack(alignment: .trailing, spacing: Spacing.step2) {
                Text(record.time)
                    .font(StrideFont.display(TypeScale.xLarge))
                    .foregroundStyle(BrandColors.text.color)
                if record.isNew {
                    RacesNewPill()
                }
            }
        }
        .padding(.vertical, Spacing.step3)
        .frame(minHeight: Spacing.step10)
        .contentShape(Rectangle())
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(accessibilityText)
        .accessibilityHint("Opens the run")
        .accessibilityAddTraits(.isButton)
    }

    private var accessibilityText: String {
        var parts = [record.distance, record.time]
        if record.isNew {
            parts.append(RacesText.newRecord)
        }
        parts.append(record.source)
        if let improvement = record.improvement {
            parts.append(improvement)
        }
        if !record.history.isEmpty {
            parts.append("Earlier records: " + record.history.joined(separator: "; "))
        }
        return parts.joined(separator: ", ")
    }
}

/// The "New PR" pill on a record set within the last week.
struct RacesNewPill: View {
    var body: some View {
        Text(RacesText.newRecord)
            .font(StrideFont.body(TypeScale.xSmall, weight: .semiBold))
            .foregroundStyle(BrandColors.onAccent2.color)
            .padding(.horizontal, Spacing.step3)
            .padding(.vertical, Spacing.step1)
            .background(BrandColors.accent2.color, in: Capsule())
    }
}

/// One scored run (Android `RaceCard`): name and day (the medal when it is a race), distance, time and VDOT, the
/// verdict, the scorer's reasons, then the user's button. The summary opens the run; the button stores the choice.
struct RacesRaceCard: View {
    let race: RacesRaceModel
    let onAction: () -> Void
    @ScaledMetric(relativeTo: .body) private var artSize: CGFloat = Spacing.step8

    var body: some View {
        StrideCard {
            NavigationLink(value: Route.activityDetail(activityId: race.id)) {
                summary
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier(RacesID.race(race.id))
            button
        }
    }

    private var summary: some View {
        VStack(alignment: .leading, spacing: Spacing.step2) {
            HStack(alignment: .top, spacing: Spacing.step3) {
                VStack(alignment: .leading, spacing: Spacing.step1) {
                    Text(race.name)
                        .font(StrideFont.body(TypeScale.large, weight: .semiBold))
                        .foregroundStyle(BrandColors.text.color)
                    Text(race.day)
                        .font(StrideFont.body(TypeScale.small))
                        .foregroundStyle(BrandColors.textMuted.color)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                if race.isRace {
                    StrideArt.sportsMedal.image
                        .frame(width: artSize, height: artSize)
                }
            }
            Text(race.metrics.joined(separator: "   "))
                .font(StrideFont.body(TypeScale.small))
                .foregroundStyle(BrandColors.textMuted.color)
            Text(race.verdict)
                .font(StrideFont.body(TypeScale.small, weight: .semiBold))
                .foregroundStyle(verdictColor)
            ForEach(race.reasons, id: \.self) { reason in
                Text("• \(reason)")
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(BrandColors.textMuted.color)
            }
        }
        .frame(maxWidth: .infinity, minHeight: Spacing.step10, alignment: .leading)
        .contentShape(Rectangle())
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(accessibilityText)
        .accessibilityHint("Opens the run")
        .accessibilityAddTraits(.isButton)
    }

    @ViewBuilder private var button: some View {
        let label = RacesText.label(race.action)
        switch race.action {
        case .undo:
            Button(label, action: onAction)
                .buttonStyle(.strideText)
                .accessibilityIdentifier(RacesID.action(race.id))
        case .reject:
            Button(label, action: onAction)
                .buttonStyle(.strideOutlined)
                .accessibilityIdentifier(RacesID.action(race.id))
        case .confirm:
            Button(label, action: onAction)
                .buttonStyle(.stridePrimary)
                .accessibilityIdentifier(RacesID.action(race.id))
        }
    }

    private var verdictColor: Color {
        switch race.tone {
        case .user: BrandColors.text.color
        case .detected: BrandColors.accentText.color
        case .possible: BrandColors.textMuted.color
        }
    }

    private var accessibilityText: String {
        let medal = race.isRace ? ["Race"] : []
        return (medal + [race.name, race.day] + race.metrics + [race.verdict] + race.reasons).joined(separator: ", ")
    }
}
