import Foundation
import StrideEngine

/// A value as shown (`text` and `unit`) and as spoken (`spoken`, the unit in full).
struct MetricValueText: Equatable, Sendable {
    let text: String
    let unit: String?
    let spoken: String
}

/// Everything a tile or a page's headline shows, in words (Android `MetricTileText`).
struct MetricTileText: Equatable, Sendable {
    let name: String
    let value: MetricValueText?
    /// The engine's status word ("Building").
    let status: String?
    /// The change line as shown (with an arrow) and as spoken (in words).
    let change: (shown: String, spoken: String)?
    /// The engine's empty reason, when the metric has no data.
    let empty: String?

    /// The one spoken label: name, value with its unit in full, status, change (or the empty reason).
    var spoken: String {
        if let empty {
            return [name, ProgressText.noData, empty].joined(separator: ", ")
        }
        return [name, value?.spoken, status, change?.spoken].compactMap { $0 }.joined(separator: ", ")
    }

    static func == (lhs: MetricTileText, rhs: MetricTileText) -> Bool {
        lhs.name == rhs.name && lhs.value == rhs.value && lhs.status == rhs.status
            && lhs.change?.shown == rhs.change?.shown && lhs.change?.spoken == rhs.change?.spoken
            && lhs.empty == rhs.empty
    }
}

/// Prints the engine's metric values with the engine's formatters (Android `MetricText.kt`): the number as the engine
/// rounded it (the catalogue's decimals), durations, paces and distances in the runner's units. Nothing here rounds,
/// converts or compares a training number.
struct MetricFormatter: Sendable {
    let catalogue: [MetricId: MetricDefinition]
    let units: Units
    /// The race the race estimate is for ("Half marathon"); nil names it generically.
    let race: String?
    var engine: StrideEngine = .shared

    private var imperial: Bool { units == .imperial }

    /// A tile's (or headline's) words.
    func tileText(_ tile: MetricTile) -> MetricTileText {
        MetricTileText(
            name: ProgressText.name(tile.id, race: race),
            value: tile.value.map { value(tile.id, $0) },
            status: engine.statusWord(of: tile),
            change: tile.change.map { change(tile.id, $0) },
            empty: engine.emptyText(of: tile))
    }

    /// The engine's value `number` of metric `id`: its text, its unit, its spoken form.
    func value(_ id: MetricId, _ number: Double) -> MetricValueText {
        let definition = catalogue[id]
        let decimals = definition?.decimals ?? 0
        let plain = engine.number(number, decimals: decimals)
        switch definition?.unit {
        case .bpm?, .ms?, .hours?, .percent?:
            return suffixed(plain, unit: definition?.unit)
        case .seconds?:
            let time = engine.duration(number)
            return MetricValueText(text: time, unit: nil, spoken: time)
        case .secPerKm?:
            let pace = engine.pace(secPerKm: number, units: units)
            return MetricValueText(
                text: pace, unit: engine.paceUnit(units), spoken: ProgressText.spokenPace(pace, imperial: imperial))
        case .km?:
            let distance = engine.distance(km: number, units: units, decimals: decimals)
            return MetricValueText(
                text: distance, unit: engine.distanceUnit(units),
                spoken: ProgressText.spokenDistance(distance, imperial: imperial))
        case .weeks?:
            let count = Int(number)
            return MetricValueText(
                text: plain, unit: ProgressText.unitWeeks(count), spoken: ProgressText.spokenWeeks(plain, count: count))
        case .tssPerDay?, .ratio?, .vdot?, nil:
            return MetricValueText(text: plain, unit: nil, spoken: plain)
        }
    }

    /// A plain number with a short unit after it ("62 ms") and spoken in full ("62 milliseconds").
    private func suffixed(_ plain: String, unit: MetricUnit?) -> MetricValueText {
        switch unit {
        case .bpm?: MetricValueText(text: plain, unit: ProgressText.unitBpm, spoken: ProgressText.spokenBpm(plain))
        case .ms?: MetricValueText(text: plain, unit: ProgressText.unitMs, spoken: ProgressText.spokenMs(plain))
        case .hours?:
            MetricValueText(text: plain, unit: ProgressText.unitHours, spoken: ProgressText.spokenHours(plain))
        case .percent?:
            MetricValueText(text: plain, unit: ProgressText.unitPercent, spoken: ProgressText.spokenPercent(plain))
        default: MetricValueText(text: plain, unit: nil, spoken: plain)
        }
    }

    /// The change line; its size has no sign, as the arrow and the words carry the direction.
    func change(_ id: MetricId, _ change: MetricChange) -> (shown: String, spoken: String) {
        let size = abs(change.delta)
        let sizeText: String
        switch catalogue[id]?.unit {
        case .seconds?, .secPerKm?, .km?:
            sizeText = value(id, size).text
        default:
            let parts = value(id, size)
            sizeText = [parts.text, parts.unit].compactMap { $0 }.joined(separator: " ")
        }
        return ProgressText.change(change.direction, size: sizeText, week: change.days == Self.weekDays)
    }

    /// An axis label on a metric page's chart, in the metric's unit.
    func axisLabel(_ id: MetricId, _ number: Double) -> String {
        switch catalogue[id]?.unit {
        case .seconds?: engine.duration(number)
        case .secPerKm?: engine.pace(secPerKm: number, units: units)
        case .km?: engine.distance(km: number, units: units, decimals: 0)
        case .ratio?: engine.number(number, decimals: 1)
        default: engine.number(number, decimals: 0)
        }
    }

    /// The tile's change compares with this many days earlier for "since last week" (else "since last month"): the
    /// catalogue's `changeDays` for the weekly ones.
    private static let weekDays = 7
}
