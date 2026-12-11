internal import StrideEngineKt

/// A day on the Performance Management Chart (`metrics.ts#PmcPoint`), rounded to 2 dp by the engine.
public struct PmcPoint: Codable, Sendable, Equatable {
    /// YYYY-MM-DD.
    public let date: String
    /// Fitness (42-day EWMA of daily load).
    public let ctl: Double
    /// Fatigue (7-day EWMA).
    public let atl: Double
    /// Form: yesterday's CTL - ATL.
    public let tsb: Double
}

/// PMC options (`pmc.ts#PmcOptions`). Leave a field nil for the engine's default.
public struct PmcOptions: Codable, Sendable, Equatable {
    public var ctlDays: Double?
    public var atlDays: Double?
    public var seedCtl: Double?
    public var seedAtl: Double?
    /// End the series on this day: extends past the last load (projection) or truncates before it.
    public var throughDate: String?

    public init(
        ctlDays: Double? = nil, atlDays: Double? = nil, seedCtl: Double? = nil, seedAtl: Double? = nil,
        throughDate: String? = nil
    ) {
        self.ctlDays = ctlDays
        self.atlDays = atlDays
        self.seedCtl = seedCtl
        self.seedAtl = seedAtl
        self.throughDate = throughDate
    }
}

extension StrideEngine {
    /// The CTL/ATL/TSB series for `dailyLoads` (`buildPmcSeries`); one point per calendar day.
    public func pmc(dailyLoads: [DailyLoad], options: PmcOptions = PmcOptions()) throws -> [PmcPoint] {
        let loads = try Bridge.json(dailyLoads)
        let opts = try Bridge.json(options)
        return try Bridge.call { try Bridge.kotlin.buildPmcSeries(dailyLoadsJson: loads, optionsJson: opts) }
            .map { PmcPoint(date: $0.date, ctl: $0.ctl, atl: $0.atl, tsb: $0.tsb) }
    }
}
