import Foundation
import StrideEngine

/// The run page's and the route map's words (IOS-130), from the `RunPage` String Catalog: the copy of Android's
/// `ActivityDetailScreen` strings. Every number in them is engine text.
enum RunsText {
    private static func text(_ value: String.LocalizationValue) -> String {
        String(localized: value, table: "RunPage")
    }

    static var title: String { text("Run") }
    static var loading: String { text("Loading the run…") }
    static var notFoundTitle: String { text("Run not found") }
    static var notFoundMessage: String { text("This activity is no longer on your device.") }
    static var race: String { text("Race") }

    // MARK: Figures

    static func label(_ kind: RunFigure.Kind) -> String {
        switch kind {
        case .distance: text("Distance")
        case .time: text("Time")
        case .pace: text("Pace")
        case .heartRate: text("Avg HR")
        case .climb: text("Climb")
        case .cadence: text("Cadence")
        case .load: text("Load")
        case .intensity: text("Intensity")
        case .efficiency: text("Efficiency factor")
        case .decoupling: text("Aerobic decoupling")
        }
    }

    static func label(_ kind: RunTrace.Kind) -> String {
        switch kind {
        case .pace: text("Pace")
        case .heartRate: text("Heart rate")
        case .elevation: text("Elevation")
        }
    }

    // MARK: Result

    static var result: String { text("Did you hit it?") }
    static var showLess: String { text("Show only the main parts") }
    static func showAll(_ count: Int) -> String { text("Show all \(count) steps") }
    static func asked(_ amount: String, at pace: String?) -> String {
        pace.map { text("Asked: \(amount) at \($0)") } ?? text("Asked: \(amount)")
    }
    static func onTheFlat(_ pace: String) -> String { text("\(pace) on the flat") }
    static var plannedSession: String { text("Planned session") }

    // MARK: Traces

    static var traces: String { text("How the run went") }
    static var tracesHint: String { text("Drag to follow the run") }

    /// What VoiceOver reads for a line: "Pace from 6:02 to 5:10 /km".
    static func summary(_ trace: RunTrace) -> String {
        let end = [trace.to, trace.unit].compactMap { $0 }.joined(separator: " ")
        return text("\(label(trace.kind)) from \(trace.from) to \(end)")
    }

    // MARK: Splits

    static var splits: String { text("Splits") }
    static var longerIsFaster: String { text("Longer is faster") }
    static var lapsFromWatch: String { text("Laps from the watch") }
    static var showLaps: String { text("Show laps from the watch") }
    static var hideLaps: String { text("Hide laps") }
    static var heartRateShort: String { text("HR") }
    static var elevationShort: String { text("Elev") }

    static func splitsSummary(_ count: Int, from first: String, to last: String) -> String {
        text("\(count) splits, from \(first) to \(last)")
    }

    /// One split in words: "1 km, 5:35 /km, E · Easy, 133 bpm".
    static func spoken(_ split: RunDetail.Split, band: String?, unit: String) -> String {
        ["\(split.label) \(unit)", "\(split.paceText) /\(unit)", band.map(bandLabel), split.heartRateText]
            .compactMap { $0 }.joined(separator: ", ")
    }

    static func spoken(_ lap: RunLapRow, unit: String) -> String {
        var parts = [text("Lap \(lap.number)"), "\(lap.distance) \(unit)", "\(lap.pace) /\(unit)"]
        if let heartRate = lap.heartRate { parts.append(text("heart rate \(heartRate)")) }
        if let climb = lap.climb { parts.append(text("climb \(climb)")) }
        return parts.joined(separator: ", ")
    }

    // MARK: Fade, zones, load

    static var fade: String { text("Did you hold up?") }
    static var zones: String { text("Time in heart-rate zones") }
    static func zone(_ number: Int) -> String { text("Z\(number)") }

    /// "Time in heart-rate zones: zone 1 11%, zone 2 44%".
    static func zonesSummary(_ bars: [RunZoneBar]) -> String {
        "\(zones): " + bars.map { text("zone \($0.number) \($0.shareText)") }.joined(separator: ", ")
    }

    static var loadDetails: String { text("How the load is worked out") }
    static var trainingLoad: String { text("Training load") }

    /// The stored method is "rtss", "trimp" or (anything else) a duration estimate.
    static func method(_ method: String) -> String {
        switch method {
        case "rtss": text("rTSS (pace)")
        case "trimp": text("TRIMP (heart rate)")
        default: text("Duration estimate")
        }
    }

    /// What a number behind the load means.
    static func meaning(_ kind: RunFigure.Kind, method: String) -> String? {
        switch kind {
        case .load:
            switch method {
            case "rtss": text("load.rtss")
            case "trimp": text("load.trimp")
            default: text("Estimated from duration only: no usable pace or heart rate for this activity.")
            }
        case .intensity: text("load.intensity")
        case .efficiency: text("load.efficiency")
        case .decoupling: text("load.decoupling")
        default: nil
        }
    }

    static var askCoach: String { text("Ask the coach about this run") }

    /// The source line under the page (Garmin brand guidelines): Garmin data is attributed, an imported file (IOS-034)
    /// and Apple Health (IOS-090) say so, demo data says it is synthetic.
    static func attribution(source: String) -> String {
        switch source {
        case "GARMIN": text("Data from Garmin Connect")
        case StrideStore.importSource: text("Imported from a FIT file")
        case StrideStore.healthSource: text("Read from Apple Health")
        default: text("Synthetic demo data — not from Garmin")
        }
    }

    // MARK: Route map (MAP-022, Android's `route_map_*` strings)

    /// What VoiceOver reads for the route at the top of the page.
    static var route: String { text("Route map of this run, with start and finish marked") }
    static var openMap: String { text("Full-screen map") }
    static var closeMap: String { text("Close map") }
    static var done: String { text("Done") }
    static var recentre: String { text("Re-centre on the route") }
    static var lineColour: String { text("Line colour") }
    static var paceColours: String { text("Pace colours") }
    static var plainLine: String { text("Plain line") }
    static var start: String { text("Start") }
    static var finish: String { text("Finish") }
    static var noPaceColours: String {
        text("Pace colours need a run recorded with time and distance, and a training pace (VDOT).")
    }

    /// What VoiceOver reads for the full-screen map; `markers` is the engine's marker count.
    static func fullMapSummary(markers: Int) -> String {
        markers == 0
            ? text("Full-screen route map of this run, with start and finish marked")
            : text("Full-screen route map of this run, with start, finish and \(markers) distance markers")
    }

    /// What the markers mark.
    static func markersKey(_ units: Units) -> String {
        units == .imperial ? text("Markers every mile") : text("Markers every kilometre")
    }

    /// A pace band's name, by the engine's band id.
    static func bandLabel(_ band: String) -> String {
        switch band {
        case "slow": text("Slower than easy")
        case "E": text("E · Easy")
        case "M": text("M · Marathon")
        case "T": text("T · Threshold")
        case "I": text("I · Interval")
        case "R": text("R · Repetition")
        default: band
        }
    }

    /// What VoiceOver reads for the legend: "Pace bands: E · Easy, T · Threshold".
    static func legendSummary(_ bands: [String]) -> String {
        text("Pace bands: \(bands.map(bandLabel).joined(separator: ", "))")
    }
}
