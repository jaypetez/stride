import StrideEngine
import SwiftUI

/// An engine text as its number and its unit: "20.53 km" is "20.53" and "km".
struct TodayFigure: Equatable {
    let value: String
    let unit: String?

    init(_ text: String) {
        let parts = text.split(separator: " ", maxSplits: 1).map(String.init)
        value = parts.first ?? text
        unit = parts.count > 1 ? parts[1] : nil
    }
}

/// The last run, which opens its page.
struct TodayLastRunCard: View {
    let run: TodayRun

    var body: some View {
        NavigationLink(value: Route.activityDetail(activityId: run.activityId)) {
            FloodlitCard(
                title: run.name, subtitle: TodayDates.dayTime(epochSec: run.startEpochSec, zone: run.timeZone)
            ) {
                StatRow([
                    stat(TodayText.distance, run.distance), stat(TodayText.time, run.time),
                    stat(TodayText.pace, run.pace),
                ])
            }
        }
        .buttonStyle(.floodlitPress)
        .accessibilityHint(TodayText.openRunHint)
        .accessibilityIdentifier(TodayID.lastRun)
    }

    private func stat(_ label: String, _ text: String) -> StatItem {
        let figure = TodayFigure(text)
        return StatItem(label: label, value: figure.value, unit: figure.unit)
    }
}

/// One reading of the runner's body, as its tile shows it.
struct TodayReading: Equatable, Identifiable {
    /// The engine's kind: "restingHr", "hrv", "sleep", "bodyBattery" or "stress".
    let id: String
    let label: String
    let value: String
    var unit: String?
    var caption: String?
    /// The value is a dash, which VoiceOver does not say.
    var isMissing = false
    /// The Progress page it opens.
    var metric: Route?

    /// The tiles, two and two. Resting HR and sleep always have one: what is not in yet says so, and is never a zero.
    /// The other readings are there only when last night's are in.
    static func all(_ beside: TodayBeside) -> [TodayReading] {
        let tiles = beside.body?.tiles ?? []
        let always = ["restingHr", "sleep"]
        let isIn = beside.bodyIsToday
        let kinds = isIn ? always + tiles.map(\.kind).filter { !always.contains($0) } : always
        return kinds.map { kind in
            let tile = tiles.first { $0.kind == kind }
            if isIn, let tile { return TodayReading(kind, value: tile.value, caption: tile.caption) }
            // Yesterday's is named as such.
            let last = tile.map { tile in [tile.value, unit(kind)].compactMap { $0 }.joined(separator: " ") }
            return missing(kind, last: last, on: beside.body?.date)
        }
    }

    private static func missing(_ kind: String, last: String?, on day: String?) -> TodayReading {
        var reading = TodayReading(kind, value: "–", caption: nil)
        if let last, let day {
            reading.caption = TodayText.notIn(last: last, day: TodayDates.day(day))
        } else {
            reading.caption = TodayText.notIn
        }
        reading.isMissing = true
        reading.unit = nil
        return reading
    }

    private static func unit(_ kind: String) -> String? {
        switch kind {
        case "restingHr": TodayText.bpm
        case "hrv": TodayText.milliseconds
        case "stress": TodayText.average
        default: nil
        }
    }

    private init(_ kind: String, value: String, caption: String?) {
        id = kind
        self.value = value
        unit = Self.unit(kind)
        switch kind {
        case "restingHr":
            label = TodayText.restingHr
            metric = .metric(id: kind)
        case "hrv":
            label = TodayText.hrv
            self.caption = caption
            metric = .metric(id: kind)
        case "sleep":
            label = TodayText.sleep
            self.caption = caption.map { TodayText.sleepScore($0) }
            metric = .metric(id: kind)
        case "bodyBattery":
            label = TodayText.bodyBattery
            self.caption = caption.map { TodayText.bodyBatteryLow($0) }
        default:
            label = TodayText.stress
        }
    }
}

/// Last night's readings; the ones with a page of their own open it.
struct TodayBodyTiles: View {
    let readings: [TodayReading]

    var body: some View {
        VStack(spacing: FloodlitSpacing.medium) {
            ForEach(Array(stride(from: 0, to: readings.count, by: 2)), id: \.self) { start in
                SideBySide {
                    ForEach(readings[start..<min(start + 2, readings.count)]) { reading in
                        if let metric = reading.metric {
                            NavigationLink(value: metric) { tile(reading) }
                                .buttonStyle(.floodlitPress)
                                .accessibilityHint(TodayText.openTrendHint)
                                .accessibilityIdentifier(TodayID.body(reading.id))
                        } else {
                            tile(reading)
                                .accessibilityIdentifier(TodayID.body(reading.id))
                        }
                    }
                }
            }
        }
    }

    private func tile(_ reading: TodayReading) -> some View {
        FloodlitStatTile(
            label: reading.label, value: reading.value, unit: reading.unit,
            spoken: reading.isMissing ? TodayText.noReading : nil, caption: reading.caption)
    }
}
