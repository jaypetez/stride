import StrideEngine
import SwiftUI

/// Planned against done for what the plan asked for, then the week's other numbers.
struct WeekFigures: View {
    let tiles: [WeekReview.Tile]

    /// Numbers side by side before a new row starts.
    private static let perRow = 3

    var body: some View {
        let planned = tiles.filter { $0.plannedText != nil }
        let others = tiles.filter { $0.plannedText == nil }.map { StatItem(label: $0.label, value: $0.valueText) }
        FloodlitCard(title: planned.isEmpty ? WeekText.figures : WeekText.plannedAndDone) {
            ForEach(planned, id: \.label) { tile in
                VStack(alignment: .leading, spacing: FloodlitSpacing.xSmall) {
                    StatRow([
                        StatItem(
                            label: tile.label, value: tile.valueText,
                            caption: tile.plannedText.map(WeekText.ofPlanned))
                    ])
                    if let share = tile.fraction {
                        ShareBar(share: share, fill: ChartColors.fitness.color, track: FloodlitColors.track.color)
                    }
                }
            }
            ForEach(Array(stride(from: 0, to: others.count, by: Self.perRow)), id: \.self) { start in
                StatRow(Array(others[start..<min(start + Self.perRow, others.count)]))
            }
        }
    }
}

struct WeekKeySessions: View {
    let sessions: [WeekReview.KeySession]

    var body: some View {
        PageRows(title: WeekText.keySessions) {
            ForEach(sessions, id: \.key) { session in
                PageRow(
                    title: session.title, subtitle: Self.words(session),
                    route: session.activityId.map { .activityDetail(activityId: $0) }
                        ?? WeekSessionKey.page(session.key),
                    hint: session.activityId == nil ? WeekText.openSession : WeekText.openRun
                )
                .accessibilityIdentifier(WeekID.session(session.key))
            }
        }
    }

    /// The day and how it went, then the session's result.
    private static func words(_ session: WeekReview.KeySession) -> String {
        let state = [PlanDates.day(session.date), session.stateText, session.resultStatusText]
        return [state.compactMap { $0 }.joined(separator: " · "), session.resultText].compactMap { $0 }
            .joined(separator: "\n")
    }
}

/// Sleep and resting heart rate against the runner's own normal.
struct WeekVitals: View {
    let vitals: [WeekReview.Vital]

    var body: some View {
        FloodlitCard(title: WeekText.body) {
            ForEach(vitals, id: \.label) { vital in
                VStack(alignment: .leading, spacing: FloodlitSpacing.xSmall) {
                    StatRow([
                        StatItem(
                            label: vital.label, value: vital.valueText, caption: WeekText.normal(vital.normalText))
                    ])
                    Text(vital.text)
                        .font(StrideFont.body(TypeScale.small))
                }
                .accessibilityElement(children: .combine)
            }
        }
    }
}

struct WeekRecords: View {
    let records: [WeekReview.Record]

    var body: some View {
        FloodlitCard(title: WeekText.records) {
            ForEach(Array(records.enumerated()), id: \.offset) { _, record in
                StatRow([
                    StatItem(
                        label: record.label, value: record.timeText,
                        caption: "\(PlanDates.day(record.date)) · \(record.detailText)")
                ])
            }
        } trailing: {
            // One tag for them all: a page has at most two.
            LeanTag(text: WeekText.newRecord)
        }
    }
}

struct WeekPlanChanges: View {
    let changes: [WeekReview.PlanChange]

    var body: some View {
        FloodlitCard(title: WeekText.changes) {
            ForEach(Array(changes.enumerated()), id: \.offset) { _, change in
                VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
                    Text(PlanDates.day(change.date))
                        .font(StrideFont.body(TypeScale.xSmall, weight: .semiBold))
                        .foregroundStyle(FloodlitColors.textMuted.color)
                    Text(WeekText.change(change.text))
                        .font(StrideFont.body(TypeScale.small))
                }
                .accessibilityElement(children: .combine)
            }
        }
    }
}

/// Next week as the Plan page has it: the sessions that matter, or that a check-in leaves none.
struct WeekNext: View {
    let review: WeekReview

    var body: some View {
        PageRows(title: WeekText.nextWeek, subtitle: review.nextWeekDistanceText.map(WeekText.nextDistance)) {
            if let note = review.nextWeekNote {
                GroupItem {
                    Text(note)
                        .font(StrideFont.body(TypeScale.medium))
                }
                .accessibilityIdentifier(WeekID.nextNote)
            }
            ForEach(review.nextSessions, id: \.key) { session in
                PageRow(
                    title: session.title,
                    subtitle: [PlanDates.day(session.date), session.whyText, session.detailText].compactMap { $0 }
                        .joined(separator: " · "),
                    route: WeekSessionKey.page(session.key), hint: WeekText.openSession
                )
                .accessibilityIdentifier(WeekID.session(session.key))
            }
        }
    }
}

/// The key of a planned session, `<date>.<index>`.
enum WeekSessionKey {
    /// The session's page; nil while the app has none.
    static func page(_ key: String) -> Route? {
        let parts = key.split(separator: ".")
        guard parts.count == 2, let index = Int(parts[1]) else { return nil }
        return BuiltPage.session(date: String(parts[0]), index: index)
    }
}

/// Rows under a heading of a page.
struct PageRows<Rows: View>: View {
    let title: String
    var subtitle: String?
    @ViewBuilder let rows: () -> Rows

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.medium) {
            VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
                SectionHeader(title)
                if let subtitle {
                    UnitText(subtitle)
                        .font(StrideFont.body(TypeScale.small))
                        .foregroundStyle(FloodlitColors.textMuted.color)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            RowGroup(content: rows)
        }
    }
}

/// A row that opens `route`, or that only says something when there is no page to open.
struct PageRow: View {
    let title: String
    let subtitle: String
    let route: Route?
    let hint: String

    var body: some View {
        if let route {
            NavigationLink(value: route) {
                LinkRowLabel(title, subtitle: subtitle)
            }
            .buttonStyle(.floodlitPress)
            .accessibilityHint(hint)
        } else {
            GroupItem {
                VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
                    Text(title)
                        .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                    UnitText(subtitle)
                        .font(StrideFont.body(TypeScale.small))
                        .foregroundStyle(FloodlitColors.textMuted.color)
                }
            }
            .accessibilityElement(children: .combine)
        }
    }
}
