internal import StrideEngineKt

/// One Daniels pace in the three units the tables print (`daniels.ts#PaceSet`).
public struct PaceSet: Codable, Sendable, Equatable {
    public let secPerKm: Double
    public let secPerMile: Double
    public let secPer400: Double
}

/// The easy range: `fast` is the quick end, `slow` the gentle end.
public struct EasyPaces: Codable, Sendable, Equatable {
    public let fast: PaceSet
    public let slow: PaceSet
}

/// T rep splits, whole seconds.
public struct ThresholdSplits: Codable, Sendable, Equatable {
    public let m400: Int
    public let m1000: Int
    public let mile: Int
}

/// I rep splits, whole seconds; nil where the book leaves them blank.
public struct IntervalSplits: Codable, Sendable, Equatable {
    public let m400: Int
    public let m1000: Int?
    public let m1200: Int?
    public let mile: Int?
}

/// R rep splits, whole seconds; nil where the book leaves them blank.
public struct RepetitionSplits: Codable, Sendable, Equatable {
    public let m200: Int
    public let m300: Int
    public let m400: Int?
    public let m600: Int?
    public let m800: Int?
}

public struct DanielsSplits: Codable, Sendable, Equatable {
    public let threshold: ThresholdSplits
    public let interval: IntervalSplits
    public let repetition: RepetitionSplits
}

/// Daniels E/M/T/I/R training paces for a VDOT (Table 5.2). `vdot` is clamped to 20-85; `outOfTable` says it was.
public struct DanielsPaces: Codable, Sendable, Equatable {
    public let vdot: Double
    public let outOfTable: Bool
    public let easy: EasyPaces
    public let marathon: PaceSet
    public let threshold: PaceSet
    public let interval: PaceSet
    public let repetition: PaceSet
    public let splits: DanielsSplits
}

extension PaceSet {
    init(_ k: StrideEngineKt.SciencePaceSet) {
        self.init(secPerKm: k.secPerKm, secPerMile: k.secPerMile, secPer400: k.secPer400)
    }
}

extension DanielsPaces {
    init(_ k: StrideEngineKt.ScienceDanielsPaces) {
        let t = k.splits.threshold
        let i = k.splits.interval
        let r = k.splits.repetition
        self.init(
            vdot: k.vdot,
            outOfTable: k.outOfTable,
            easy: EasyPaces(fast: PaceSet(k.easy.fast), slow: PaceSet(k.easy.slow)),
            marathon: PaceSet(k.marathon),
            threshold: PaceSet(k.threshold),
            interval: PaceSet(k.interval),
            repetition: PaceSet(k.repetition),
            splits: DanielsSplits(
                threshold: ThresholdSplits(m400: Int(t.m400), m1000: Int(t.m1000), mile: Int(t.mile)),
                interval: IntervalSplits(m400: Int(i.m400), m1000: i.m1000.int, m1200: i.m1200.int, mile: i.mile.int),
                repetition: RepetitionSplits(
                    m200: Int(r.m200), m300: Int(r.m300), m400: r.m400.int, m600: r.m600.int, m800: r.m800.int)
            )
        )
    }
}

extension StrideEngine {
    /// Daniels training paces and rep splits for `vdot` (`danielsPaces`). Throws on NaN.
    public func paces(vdot: Double) throws -> DanielsPaces {
        DanielsPaces(try Bridge.call { try Bridge.kotlin.danielsPaces(vdot: vdot) })
    }

    /// Velocity in m/min whose Daniels-Gilbert oxygen cost is `vo2` (`velocityAtVo2`).
    public func velocityAtVo2(_ vo2: Double) throws -> Double {
        try Bridge.call { try Bridge.kotlin.velocityAtVo2(vo2: vo2) }
    }
}
