internal import StrideEngineKt

// The run page (IOS-130, Android's `ActivityDetailScreen`): core:shared's `RunPage` and `RunPageRoute` over a run's stored
// rows. The page crosses as JSON: it is display data, every number is text or a place on a scale. A list with a value for
// each drawn moment has as many as the others, so one index reads them all.

/// The stored columns of a run's metrics that the page shows.
public struct RunPageMetrics: Codable, Sendable, Equatable {
    public let load: Double
    /// As stored: "rtss", "trimp" or "duration".
    public let method: String
    public let intensityFactor: Double?
    public let efficiencyFactor: Double?
    public let decouplingPct: Double?
    /// Seconds per zone with commas between them.
    public let hrZoneSeconds: String?

    public init(
        load: Double, method: String, intensityFactor: Double? = nil, efficiencyFactor: Double? = nil,
        decouplingPct: Double? = nil, hrZoneSeconds: String? = nil
    ) {
        self.load = load
        self.method = method
        self.intensityFactor = intensityFactor
        self.efficiencyFactor = efficiencyFactor
        self.decouplingPct = decouplingPct
        self.hrZoneSeconds = hrZoneSeconds
    }
}

/// One run as stored. The streams, the route and the saved plan come beside it.
public struct RunPageRequest: Codable, Sendable, Equatable {
    public var activity: RecordedActivity
    public var metrics: RunPageMetrics?
    public var laps: [Lap] = []
    /// The stored progress of the saved plan.
    public var progress: [ProgressRow] = []
    public var conditions: RaceConditions?
    /// How it felt. The page's own card reads and keeps the answer, so the app leaves it out.
    public var feel: RunFeel?
    /// A race, after the runner's verdicts.
    public var isRace = false
    /// What the pace colours are judged by (``EngineDay/currentVdot``); nil leaves them out.
    public var vdot: Double?
    /// ``EngineDay/isResting``: nothing is said about the next runs.
    public var resting = true
    /// The phone's zone.
    public var zone: String
    /// "Hide start and finish", in metres.
    public var trimMetres = 0
    public var imperial = false

    public init(activity: RecordedActivity, zone: String) {
        self.activity = activity
        self.zone = zone
    }
}

/// One number as text; the screen names it. ``unit`` is nil where the name says enough.
public struct RunFigure: Codable, Sendable, Equatable {
    public enum Kind: String, Codable, Sendable {
        case distance = "DISTANCE"
        case time = "TIME"
        case pace = "PACE"
        case heartRate = "HEART_RATE"
        case climb = "CLIMB"
        case cadence = "CADENCE"
        case load = "LOAD"
        case intensity = "INTENSITY"
        case efficiency = "EFFICIENCY"
        case decoupling = "DECOUPLING"
    }

    public let kind: Kind
    public let value: String
    public let unit: String?
}

/// How the load was worked out ("rtss", "trimp" or "duration"), and the numbers behind it.
public struct RunLoadDetails: Codable, Sendable, Equatable {
    public let method: String
    public let figures: [RunFigure]
}

/// One heart-rate zone: its bar next to the longest one (0 to 1), its share and its time.
public struct RunZoneBar: Codable, Sendable, Equatable {
    public let number: Int
    public let fraction: Double
    public let shareText: String
    public let timeText: String
}

/// One lap from the watch.
public struct RunLapRow: Codable, Sendable, Equatable {
    public let number: Int
    public let distance: String
    public let pace: String
    public let heartRate: String?
    public let climb: String?
}

/// One line over the run, a value per drawn moment.
public struct RunTrace: Codable, Sendable, Equatable {
    public enum Kind: String, Codable, Sendable {
        case pace = "PACE"
        case heartRate = "HEART_RATE"
        case elevation = "ELEVATION"
    }

    public struct Tick: Codable, Sendable, Equatable {
        public let value: Double
        public let label: String
    }

    public let kind: Kind
    public let unit: String?
    /// Faster is higher: small values are at the top.
    public let inverted: Bool
    /// Kept to the scale of ``ticks``; nil is a gap.
    public var values: [Double?]
    /// What was measured, as text.
    public var texts: [String?]
    /// The range without the outliers, the slow, low end first.
    public let from: String
    public let to: String
    public let ticks: [Tick]
}

/// The label of a drawn moment on the time axis.
public struct RunTimeLabel: Codable, Sendable, Equatable {
    public let index: Int
    public let text: String
}

/// How a step, or the whole session, went.
public enum StepStatus: String, Codable, Sendable, CaseIterable {
    case onTarget = "on_target"
    case aLittleFast = "a_little_fast"
    case aLittleSlow = "a_little_slow"
    case cutShort = "cut_short"
    case notFound = "not_found"
    case couldNotCompare = "could_not_compare"
}

/// The planned session a run was matched to; ``key`` is `<date>.<index>`.
public struct PlannedSessionLink: Codable, Sendable, Equatable {
    public let key: String
    /// YYYY-MM-DD.
    public let date: String
    public let title: String
    /// "Done", "Partly done".
    public let statusText: String
}

/// The engine's words for a run: the planned session, how it went step by step, the splits and the fade.
public struct RunDetail: Codable, Sendable, Equatable {
    public struct Headline: Codable, Sendable, Equatable {
        public let label: String
        public let valueText: String
        public let unit: String
    }

    public struct Step: Codable, Sendable, Equatable {
        public let label: String
        /// A faster part: what the session was about.
        public let key: Bool
        public let plannedText: String
        public let targetPaceText: String?
        public let actualText: String?
        public let actualPaceText: String?
        /// The pace that was judged when hills made a difference.
        public let gradeAdjustedPaceText: String?
        public let heartRateText: String?
        public let status: StepStatus
        public let statusText: String
    }

    public struct Execution: Codable, Sendable, Equatable {
        public let status: StepStatus
        public let statusText: String
        public let summary: String
        public let steps: [Step]
        public let notes: [String]
    }

    public struct Split: Codable, Sendable, Equatable {
        public let label: String
        public let paceText: String
        public let heartRateText: String?
        /// 0 to 1; longer is faster.
        public let fraction: Double
        /// The last, shorter piece.
        public let partial: Bool
    }

    public struct Fade: Codable, Sendable, Equatable {
        public enum Word: String, Codable, Sendable {
            case held
            case someFade = "some_fade"
            case faded
        }

        public let comparable: Bool
        public let word: Word?
        public let title: String
        /// Why, when it could not be compared.
        public let text: String
        public let caveat: String?
    }

    public let activityId: Int64
    public let headline: [Headline]
    public let session: PlannedSessionLink?
    public let execution: Execution?
    /// "km" or "mi".
    public let splitUnit: String
    public let splits: [Split]
    public let fade: Fade?
    public let feel: RunFeelView?
}

/// Everything on the run page but its route.
public struct RunPage: Codable, Sendable, Equatable {
    public let activityId: Int64
    public let name: String
    /// As ``RecordedActivity/sport``, for the icon.
    public let sport: String
    public let sportLabel: String
    public let isRun: Bool
    public let isRace: Bool
    public let startEpochSec: Int64
    public let timeZone: String?
    public let source: String
    /// The big number: the distance, or the time of an activity without one.
    public let lead: RunFigure
    public let figures: [RunFigure]
    public let detail: RunDetail
    /// The pace band of each split ("slow", "E" to "R"): the route's colours. Empty without one to judge by.
    public let splitBands: [String]
    public let laps: [RunLapRow]
    public let zones: [RunZoneBar]
    public let load: RunLoadDetails?
    public var traces: [RunTrace]
    public let timeLabels: [RunTimeLabel]
    /// "4.20 km · 23:10" for each drawn moment.
    public var moments: [String]
    /// The run as a shape, 0 to 1, higher is faster or harder. Nil is a gap.
    public var silhouette: [Double?]
}

/// The run's route for every place the page draws it.
public struct RunPageRoute: Sendable, Equatable {
    /// The whole map.
    public let layers: RouteLayers
    /// As ``layers``, with few enough markers for the top of the page.
    public let hero: RouteLayers
    /// Where the runner was at each drawn moment: nil off the shown line, empty when nobody knows.
    public let positions: [RoutePoint?]
    let ref: KotlinRef<EngineRunPageRoute>

    public static func == (lhs: Self, rhs: Self) -> Bool {
        lhs.layers == rhs.layers && lhs.hero == rhs.hero && lhs.positions == rhs.positions
    }
}

extension StrideEngine {
    /// The whole run page beside the saved `plan`. With what `past` knows, the run is not compared with the session of a
    /// day that a check-in or tired readings eased, nor held against one of a week nothing is known of any more.
    public func runPage(
        _ request: RunPageRequest, plan: TrainingPlan?, streams: ActivityStreams?, past: PlanPast? = nil
    ) throws -> RunPage {
        let json = try Bridge.json(request)
        let kept = past?.kept ?? .nothing
        let page = try Bridge.call {
            try RunPageBridge.shared.page(
                requestJson: json, plan: plan?.ref.value, streams: streams?.kotlin, kept: kept.kotlin,
                log: past?.log.text, today: past?.today ?? "")
        }
        return try MetricsJSON.decode(RunPage.self, page, "run page")
    }

    /// The run's stored route (`timeSec` and `distanceM` have a value per point); nil when "Hide start and finish" leaves
    /// nothing of it.
    public func runPageRoute(
        _ request: RunPageRequest, polyline: String, timeSec: [Double]?, distanceM: [Double]?,
        streams: ActivityStreams?
    ) throws -> RunPageRoute? {
        let json = try Bridge.json(request)
        let route = try Bridge.call {
            try RunPageBridge.shared.route(
                requestJson: json, polyline: polyline, timeSec: timeSec.map(Bridge.kotlinArray),
                distanceM: distanceM.map(Bridge.kotlinArray), streams: streams?.kotlin)
        }
        return route.map { route in
            RunPageRoute(
                layers: RouteLayers(route.layers), hero: RouteLayers(route.hero),
                positions: (0..<Int(route.count)).map { index in
                    route.position(index: Int32(index)).map { RoutePoint(lat: $0.lat, lng: $0.lng) }
                },
                ref: KotlinRef(route))
        }
    }

    /// The ``RunPageRoute/positions`` in a `width` x `height` box, in the frame ``routeLayersDrawing(_:width:height:padding:)``
    /// draws the line in.
    public func runSpots(_ route: RunPageRoute, width: Double, height: Double, padding: Double) throws -> [SpotPlace?] {
        let spots = try Bridge.call {
            try route.ref.value.spots(width: width, height: height, padding: padding)
        }
        var places = zip(spots.xs, spots.ys).map { SpotPlace(across: $0.doubleValue, down: $1.doubleValue) }
            .makeIterator()
        return route.positions.map { $0 == nil ? nil : places.next() }
    }
}

/// A place in a box, in points from its top left corner.
public struct SpotPlace: Sendable, Equatable {
    public let across: Double
    public let down: Double
}

extension EngineDay {
    /// A check-in rests today or stops training, or today could not be worked out: what is said of a run already done has no
    /// advice for the next ones then.
    public var isResting: Bool { RunPageBridge.shared.resting(day: ref.value) }

    /// The VDOT the pace colours of a past run are judged by; nil when it is not known.
    public var currentVdot: Double? { RunPageBridge.shared.currentVdot(day: ref.value)?.doubleValue }
}
