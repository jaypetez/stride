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
    /// Why there is no value: the engine's empty reason, or that training is stopped.
    let empty: String?
    /// There is a number, but not while training is stopped.
    var isStopped = false

    /// The one spoken label: name, value with its unit in full, status, change (or the empty reason).
    var spoken: String {
        if let empty {
            return (isStopped ? [name, empty] : [name, ProgressText.noData, empty]).joined(separator: ", ")
        }
        return [name, value?.spoken, status, change?.spoken].compactMap { $0 }.joined(separator: ", ")
    }

    static func == (lhs: MetricTileText, rhs: MetricTileText) -> Bool {
        lhs.name == rhs.name && lhs.value == rhs.value && lhs.status == rhs.status
            && lhs.change?.shown == rhs.change?.shown && lhs.change?.spoken == rhs.change?.spoken
            && lhs.empty == rhs.empty && lhs.isStopped == rhs.isStopped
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
            empty: tile.stopped ? engine.trainingPaused : engine.emptyText(of: tile), isStopped: tile.stopped)
    }

    /// The engine's value `number` of metric `id`: its text, its unit, its spoken form. Form has a sign.
    func value(_ id: MetricId, _ number: Double) -> MetricValueText {
        guard id == .form else { return size(id, number) }
        let decimals = catalogue[id]?.decimals ?? 0
        return MetricValueText(
            text: engine.signed(number, decimals: decimals), unit: nil, spoken: spoken(number, decimals: decimals))
    }

    /// `number` for VoiceOver, which skips the minus sign.
    func spoken(_ number: Double, decimals: Int = 0) -> String {
        number < 0
            ? ProgressText.spokenMinus(engine.number(abs(number), decimals: decimals))
            : engine.number(number, decimals: decimals)
    }

    /// A value, or the size of a change, without a sign.
    private func size(_ id: MetricId, _ number: Double) -> MetricValueText {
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
    func change(_ id: MetricId, _ stored: MetricChange) -> (shown: String, spoken: String) {
        let isPace = catalogue[id]?.unit == .secPerKm
        // A pace's change is between the two paces as they are printed.
        let change = isPace ? (try? engine.paceChange(stored, units: units)) ?? stored : stored
        let parts = size(id, abs(change.delta))
        let sizeText: String
        switch catalogue[id]?.unit {
        case .secPerKm?:
            // In the runner's units already.
            sizeText = engine.duration(abs(change.delta))
        case .seconds?, .km?:
            sizeText = parts.text
        default:
            sizeText = [parts.text, parts.unit].compactMap { $0 }.joined(separator: " ")
        }
        return ProgressText.change(change.direction, size: sizeText, week: change.days == Self.weekDays)
    }

    /// The tile's change compares with this many days earlier for "since last week" (else "since last month"): the
    /// catalogue's `changeDays` for the weekly ones.
    private static let weekDays = 7
}
