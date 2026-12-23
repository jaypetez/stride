import SwiftUI
import WidgetKit

/// Stride's widgets (IOS-092): the Today widget.
@main
struct StrideWidgetsBundle: WidgetBundle {
    var body: some Widget {
        TodayRunWidget()
    }
}

/// Today's run on the Home Screen (small, medium) and the Lock Screen (rectangular, inline). Tapping it opens Today.
struct TodayRunWidget: Widget {
    static let kind = "org.stride.app.widgets.today"

    var body: some WidgetConfiguration {
        StaticConfiguration(kind: Self.kind, provider: TodayTimelineProvider()) { entry in
            TodayWidgetView(snapshot: entry.snapshot, family: entry.family, isCurrent: entry.isCurrent)
                .containerBackground(BrandColors.surface.color, for: .widget)
                .widgetURL(URL(string: "stride://today"))
        }
        .configurationDisplayName(WidgetText.widgetName)
        .description(WidgetText.widgetDescription)
        .supportedFamilies([.systemSmall, .systemMedium, .accessoryRectangular, .accessoryInline])
    }
}

/// One timeline entry: the snapshot as of `date`.
struct TodayEntry: TimelineEntry {
    let date: Date
    let snapshot: TodaySnapshot?
    let family: WidgetFamily
    /// The snapshot is for `date`'s day.
    let isCurrent: Bool
}

/// Reads the snapshot the app wrote (never the database). The app reloads the timeline after each sync, re-plan and
/// day change; on its own the widget asks again when the next day starts, and then says the snapshot is old until
/// the app writes today's.
struct TodayTimelineProvider: TimelineProvider {
    func placeholder(in context: Context) -> TodayEntry {
        TodayEntry(date: Date(), snapshot: nil, family: context.family, isCurrent: true)
    }

    func getSnapshot(in context: Context, completion: @escaping (TodayEntry) -> Void) {
        completion(entry(at: Date(), family: context.family))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<TodayEntry>) -> Void) {
        let now = Date()
        let entry = entry(at: now, family: context.family)
        completion(Timeline(entries: [entry], policy: .after(TodaySnapshotDay.nextDay(after: now))))
    }

    private func entry(at date: Date, family: WidgetFamily) -> TodayEntry {
        let snapshot = TodaySnapshotFile.appGroupFile()?.read()
        let current = snapshot.map { $0.date == TodaySnapshotDay.key(of: date) } ?? true
        return TodayEntry(date: date, snapshot: snapshot, family: family, isCurrent: current)
    }
}
