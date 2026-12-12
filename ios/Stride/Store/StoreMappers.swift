import Foundation
import StrideEngine

/// Maps the engine's model types to stored rows, as Android's
/// `core:database` `Mappers.kt` does: the values are copied unchanged, never
/// computed (ADR 0012). The only derived column is `activity.local_date`,
/// which is a calendar lookup, not training maths.
extension ActivityRecord {
    /// The row for an activity. `fallbackZone` is the phone's zone, used when
    /// the activity has no zone or one that does not parse (Android
    /// `Activity.toEntity(clock.zone())`).
    init(_ activity: RecordedActivity, fallbackZone: TimeZone) {
        self.init(
            id: activity.id, name: activity.name, sport: activity.sport, startEpochSec: activity.startEpochSec,
            localDate: StoreDates.localDate(
                startEpochSec: activity.startEpochSec, timeZone: activity.timeZone, fallback: fallbackZone),
            timeZone: activity.timeZone, durationSec: activity.durationSec, movingTimeSec: activity.movingTimeSec,
            distanceM: activity.distanceM, elevationGainM: activity.elevationGainM, avgHr: activity.avgHr,
            maxHr: activity.maxHr, avgSpeedMps: activity.avgSpeedMps, maxSpeedMps: activity.maxSpeedMps,
            avgCadenceSpm: activity.avgCadenceSpm, calories: activity.calories, source: activity.source,
            hasStreams: activity.hasStreams, isRaceFlagged: activity.isRaceFlagged)
    }
}

extension LapRecord {
    /// The row for a lap (Android `Lap.toEntity()`).
    init(_ lap: Lap) {
        self.init(
            activityId: lap.activityId, lapIndex: lap.index, startOffsetSec: lap.startOffsetSec,
            durationSec: lap.durationSec, distanceM: lap.distanceM, avgHr: lap.avgHr, maxHr: lap.maxHr,
            avgSpeedMps: lap.avgSpeedMps, elevationGainM: lap.elevationGainM, avgCadenceSpm: lap.avgCadenceSpm)
    }
}

extension StreamRecord {
    /// The row for an activity's streams, each channel packed by ``StreamCodec``
    /// (Android `ActivityStreams.toEntity()`).
    init(_ streams: ActivityStreams) {
        self.init(
            activityId: streams.activityId, sampleCount: streams.timeSec.count,
            timeSec: StreamCodec.encode(streams.timeSec), heartRate: streams.heartRate.map(StreamCodec.encode),
            speedMps: streams.speedMps.map(StreamCodec.encode), distanceM: streams.distanceM.map(StreamCodec.encode),
            altitudeM: streams.altitudeM.map(StreamCodec.encode),
            cadenceSpm: streams.cadenceSpm.map(StreamCodec.encode))
    }
}

extension RouteRecord {
    /// The row for an activity's route, its channels packed by ``StreamCodec``
    /// (Android `ActivityRoute.toEntity()`).
    init(_ route: ActivityRoute) {
        self.init(
            activityId: route.activityId, polyline: route.polyline, pointCount: route.pointCount,
            timeSec: route.timeSec.map(StreamCodec.encode), distanceM: route.distanceM.map(StreamCodec.encode))
    }

    /// The route this row holds (Android `RouteEntity.toModel()`).
    var route: ActivityRoute {
        ActivityRoute(
            activityId: activityId, polyline: polyline, pointCount: pointCount,
            timeSec: timeSec.map(StreamCodec.decode), distanceM: distanceM.map(StreamCodec.decode))
    }
}

extension DailyWellnessRecord {
    /// The row for a day of wellness (Android `DailyWellness.toEntity()`).
    init(_ day: DailyWellness) {
        self.init(
            date: day.date, restingHr: day.restingHr, hrvLastNightMs: day.hrvLastNightMs,
            hrvWeeklyAvgMs: day.hrvWeeklyAvgMs, hrvStatus: day.hrvStatus, sleepSec: day.sleepSec,
            sleepScore: day.sleepScore, stressAvg: day.stressAvg, bodyBatteryHigh: day.bodyBatteryHigh,
            bodyBatteryLow: day.bodyBatteryLow, steps: day.steps, weightKg: day.weightKg, source: day.source)
    }
}

/// How a stream channel is stored: one little-endian float32 per sample, NaN
/// for a gap, byte for byte what Android's `StreamCodec` writes, so a
/// database row means the same on both apps.
enum StreamCodec {
    static func encode(_ values: [Double]) -> Data {
        var data = Data(capacity: values.count * MemoryLayout<UInt32>.size)
        for value in values {
            withUnsafeBytes(of: Float(value).bitPattern.littleEndian) { data.append(contentsOf: $0) }
        }
        return data
    }

    /// The samples of a packed channel; trailing bytes short of a sample are
    /// ignored, as Android's `FloatBuffer` does.
    static func decode(_ data: Data) -> [Double] {
        let bytes = [UInt8](data)
        let width = MemoryLayout<UInt32>.size
        return stride(from: 0, to: bytes.count - bytes.count % width, by: width).map { start in
            var bits: UInt32 = 0
            for (shift, byte) in bytes[start..<start + width].enumerated() {
                bits |= UInt32(byte) << (shift * 8)
            }
            return Double(Float(bitPattern: bits))
        }
    }
}

/// Calendar days for stored rows.
enum StoreDates {
    /// `YYYY-MM-DD` of an instant in a zone.
    static func day(of date: Date, in zone: TimeZone) -> String {
        date.formatted(Date.ISO8601FormatStyle(timeZone: zone).year().month().day())
    }

    /// The day an activity counts towards: its start in the zone it was
    /// recorded in, so a run abroad keeps its local date (Android
    /// `Activity.localDate`, AUD-029). Falls back to `fallback` when the zone
    /// is missing or does not parse.
    static func localDate(startEpochSec: Int64, timeZone: String?, fallback: TimeZone) -> String {
        let zone = timeZone.flatMap(Self.zone) ?? fallback
        return day(of: Date(timeIntervalSince1970: TimeInterval(startEpochSec)), in: zone)
    }

    /// An IANA zone id, or a fixed offset as `java.time.ZoneId.of` reads it
    /// (`Z`, `+09:00`, `-0530`, `+02`); nil when it is neither.
    static func zone(_ identifier: String) -> TimeZone? {
        if identifier == "Z" { return TimeZone(identifier: "UTC") }
        let sign = identifier.first
        guard sign == "+" || sign == "-" else { return TimeZone(identifier: identifier) }
        let body = identifier.dropFirst()
        let parts = body.split(separator: ":", omittingEmptySubsequences: false)
        let fields: [Substring]
        switch (parts.count, body.count) {
        case (1, 2):
            fields = [body]
        case (1, 4):
            fields = [body.prefix(2), body.suffix(2)]
        case (2, 5):
            fields = parts
        default:
            return nil
        }
        let isTwoDigits = { (field: Substring) in field.count == 2 && field.allSatisfy { $0.isASCII && $0.isNumber } }
        guard fields.allSatisfy(isTwoDigits),
            let hours = Int(fields[0]), let minutes = fields.count > 1 ? Int(fields[1]) : 0,
            hours <= 18, minutes < 60
        else { return nil }
        let seconds = (hours * 60 + minutes) * 60
        return TimeZone(secondsFromGMT: sign == "-" ? -seconds : seconds)
    }
}
