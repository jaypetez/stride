import SwiftUI
import WidgetKit

/// The Today widget's content for one family (IOS-092): today's session after the adaptation rules, its pace and the
/// week so far, from the snapshot the app wrote. Small and medium on the Home Screen, rectangular and inline on the
/// Lock Screen. Every number is engine text; the bar's length is the engine's fraction.
struct TodayWidgetView: View {
    let snapshot: TodaySnapshot?
    let family: WidgetFamily
    /// False when the snapshot is from an earlier day.
    var isCurrent = true

    /// What the widget says, by the state of the day.
    private var content: TodayWidgetContent {
        TodayWidgetContent(snapshot: snapshot, isCurrent: isCurrent)
    }

    var body: some View {
        Group {
            switch family {
            case .accessoryInline:
                Text(content.inline)
            case .accessoryRectangular:
                TodayWidgetRectangular(content: content)
            case .systemMedium:
                TodayWidgetHome(content: content, medium: true)
            default:
                TodayWidgetHome(content: content, medium: false)
            }
        }
        .accessibilityElement(children: .combine)
    }
}

/// The words and values of one widget, chosen from the snapshot's kind.
struct TodayWidgetContent: Equatable {
    var header: String
    var title: String
    var message: String?
    var session: TodaySnapshot.Session?
    var changedFrom: String?
    var week: TodaySnapshot.Week?
    var inline: String

    init(snapshot: TodaySnapshot?, isCurrent: Bool) {
        guard let snapshot, isCurrent else {
            header = WidgetText.today
            title = snapshot == nil ? WidgetText.nothingPlanned : WidgetText.stale
            message = snapshot == nil ? WidgetText.nothingPlannedMessage : WidgetText.staleMessage
            inline = title
            return
        }
        header = snapshot.week.weekNumber.map(WidgetText.todayInWeek) ?? WidgetText.today
        week = snapshot.week
        switch snapshot.kind {
        case .session, .suggested:
            let first = snapshot.sessions.first
            session = first
            title = snapshot.sessions.map(\.title).joined(separator: " + ")
            if snapshot.kind == .suggested {
                header = WidgetText.suggested
            }
            changedFrom = snapshot.planned.isEmpty ? nil : WidgetText.changed(snapshot.planned.joined(separator: ", "))
            inline = WidgetText.inlineRun(title)
        case .done:
            // A check-in holds the day, and it was run before that: a record, with no pace.
            title = WidgetText.done
            message = snapshot.note
            inline = title
        case .rest:
            title = WidgetText.restDay
            // Set when a check-in holds today's race.
            message = snapshot.note ?? WidgetText.restMessage
            inline = title
        case .halted:
            title = WidgetText.paused
            message = snapshot.note ?? WidgetText.pausedMessage
            inline = title
        case .unread:
            title = WidgetText.stale
            week = nil
            inline = title
        case .empty:
            title = WidgetText.nothingPlanned
            message = WidgetText.nothingPlannedMessage
            inline = title
        }
    }

    /// "20.4 km of 48.0 km", or "20.4 km this week" without a plan.
    var weekLine: String? {
        guard let week else { return nil }
        guard let planned = week.plannedText else { return WidgetText.weekDone(week.doneText) }
        return WidgetText.weekProgress(week.doneText, of: planned)
    }
}

/// The Home Screen widget: the header, the session and its pace, then the week's bar. The medium one adds the
/// totals and the step text.
struct TodayWidgetHome: View {
    let content: TodayWidgetContent
    let medium: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step2) {
            HStack(spacing: Spacing.step2) {
                StrideIcon.personSimpleRun.image
                    .resizable()
                    .frame(width: Spacing.step5, height: Spacing.step5)
                    .foregroundStyle(BrandColors.accentText.color)
                    .accessibilityHidden(true)
                Text(content.header)
                    .font(StrideFont.body(TypeScale.xSmall, weight: .semiBold))
                    .foregroundStyle(BrandColors.textMuted.color)
                    .lineLimit(1)
            }
            Text(content.title)
                .font(StrideFont.body(medium ? TypeScale.large : TypeScale.medium, weight: .bold))
                .foregroundStyle(BrandColors.text.color)
                .lineLimit(medium ? 2 : 3)
                .minimumScaleFactor(0.8)
            if let session = content.session {
                sessionLines(session)
            } else if let message = content.message {
                Text(message)
                    .font(StrideFont.body(TypeScale.xSmall))
                    .foregroundStyle(BrandColors.textMuted.color)
                    .lineLimit(medium ? 2 : 3)
            }
            if let changed = content.changedFrom {
                Text(changed)
                    .font(StrideFont.body(TypeScale.xSmall))
                    .foregroundStyle(BrandColors.textMuted.color)
                    .lineLimit(1)
            }
            Spacer(minLength: 0)
            if let line = content.weekLine {
                TodayWidgetWeekBar(line: line, fraction: content.week?.fraction)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
    }

    @ViewBuilder
    private func sessionLines(_ session: TodaySnapshot.Session) -> some View {
        if medium, let details = session.detailsText {
            Text(details)
                .font(StrideFont.body(TypeScale.xSmall, weight: .semiBold))
                .foregroundStyle(BrandColors.text.color)
                .lineLimit(1)
        }
        if medium, let steps = session.stepsText, steps != session.title {
            Text(steps)
                .font(StrideFont.body(TypeScale.xSmall))
                .foregroundStyle(BrandColors.textMuted.color)
                .lineLimit(2)
        }
        if let pace = session.paceText {
            Text(pace)
                .font(StrideFont.body(TypeScale.xSmall, weight: .semiBold))
                .foregroundStyle(BrandColors.accentText.color)
                .lineLimit(medium ? 1 : 2)
                .minimumScaleFactor(0.8)
        }
    }
}

/// The week's progress: its words over a bar as long as the engine's fraction (none without a plan).
struct TodayWidgetWeekBar: View {
    let line: String
    let fraction: Double?

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step1) {
            Text(line)
                .font(StrideFont.body(TypeScale.xSmall))
                .foregroundStyle(BrandColors.textMuted.color)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
            if let fraction {
                ProgressView(value: fraction)
                    .tint(BrandColors.accent.color)
                    .accessibilityHidden(true)
            }
        }
    }
}

/// The Lock Screen's rectangular widget: the session (or the day's state), its pace and the week, in the system's
/// tinted style.
struct TodayWidgetRectangular: View {
    let content: TodayWidgetContent

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(content.title)
                .font(.headline)
                .lineLimit(1)
                .widgetAccentable()
            if let pace = content.session?.paceText ?? content.session?.detailsText {
                Text(pace)
                    .font(.caption)
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
            } else if let message = content.message {
                Text(message)
                    .font(.caption)
                    .lineLimit(1)
            }
            if let line = content.weekLine {
                Text(line)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}
