internal import StrideEngineKt

// The "Lanes and splits" plan view (IOS-046): the whole screen as data from core:shared's `PlanViews` (Android's
// `planVisuals` plus every number already formatted as Android prints it), and core:science's plan visuals for
// plan-visuals.json. Every value is the engine's; the app only draws and words it.

// MARK: - Plan visuals (plan-visuals.json)

/// One bar of a workout glyph (`plan-visuals.ts#GlyphSegment`): x/y/w/h in the glyph's design units.
public struct GlyphSegment: Encodable, Sendable, Equatable {
    /// "E".."R", "recovery" or "rest".
    public let zone: String
    /// The `chart.zones` index for E..R; nil for recovery and rest.
    public let zoneIndex: Int?
    public let level: Int
    public let durationSec: Double
    public let x: Double
    public let y: Double
    public let w: Double
    public let h: Double
}

/// A session's shape (`plan-visuals.ts#WorkoutGlyph`): width is time, height one of six levels.
public struct WorkoutGlyph: Encodable, Sendable, Equatable {
    public let width: Double
    public let height: Double
    /// SVG path data.
    public let d: String
    public let segments: [GlyphSegment]
    public let durationSec: Double
}

/// One week of the season strip (`plan-visuals.ts#SeasonStripWeek`).
public struct SeasonStripWeek: Encodable, Sendable, Equatable {
    public let weekNumber: Int
    public let danielsPhase: String?
    public let startDate: String
    public let endDate: String
    public let plannedKm: Double
    public let completedKm: Double
    public let qualityLetters: [String]
    public let isToday: Bool
    public let isRaceWeek: Bool
}

/// A run of weeks in one Daniels phase.
public struct PhaseBand: Encodable, Sendable, Equatable {
    public let phase: String
    public let fromWeek: Int
    public let toWeek: Int
}

/// The season strip (`plan-visuals.ts#SeasonStrip`).
public struct SeasonStrip: Encodable, Sendable, Equatable {
    public let weeks: [SeasonStripWeek]
    public let bands: [PhaseBand]
    public let maxKm: Double
    public let todayWeek: Int?
    public let raceWeek: Int?
}

/// One zone of a week against its cap (`plan-visuals.ts#ZoneVsCap`).
public struct ZoneVsCap: Encodable, Sendable, Equatable {
    public let zone: String
    public let zoneIndex: Int
    public let km: Double
    public let sharePct: Double
    public let sessionKm: Double?
    public let capKm: Double?
    /// "under", "at" or "over"; nil for E.
    public let status: String?
}

/// The long run against its cap (`plan-visuals.ts#LongVsCap`).
public struct LongVsCap: Encodable, Sendable, Equatable {
    public let km: Double
    public let capKm: Double
    public let durationSec: Double
    public let capSec: Double
    public let status: String
}

/// A week's intensity against the Daniels caps (`plan-visuals.ts#WeekIntensityVsCaps`).
public struct WeekIntensityVsCaps: Encodable, Sendable, Equatable {
    public let weekNumber: Int
    public let weekKm: Double
    public let zones: [ZoneVsCap]
    public let long: LongVsCap?
}

/// One lane of the pace ladder (`plan-visuals.ts#PaceLane`).
public struct PaceLane: Encodable, Sendable, Equatable {
    public let zone: String
    public let zoneIndex: Int
    public let slowSec: Double
    public let fastSec: Double
    public let label: String
    public let per400SlowSec: Double
    public let per400FastSec: Double
    public let per400Label: String
    public let from: Double
    public let to: Double
}

public struct LadderTick: Encodable, Sendable, Equatable {
    public let sec: Double
    public let label: String
    public let pos: Double
}

public struct LadderAxis: Encodable, Sendable, Equatable {
    public let slowSec: Double
    public let fastSec: Double
    public let ticks: [LadderTick]
}

/// The pace ladder (`plan-visuals.ts#PaceLadder`).
public struct PaceLadder: Encodable, Sendable, Equatable {
    public let vdot: Double
    public let units: String
    public let unit: String
    public let per400Unit: String
    public let axis: LadderAxis
    public let lanes: [PaceLane]
}

// MARK: - The plan screen (core:shared PlanViews)

/// The whole plan screen for one plan as of a day (core:shared `PlanView`). Numbers are display text; dates are
/// YYYY-MM-DD keys for the app to print in the phone's locale.
public struct PlanView: Encodable, Sendable, Equatable {
    public let summary: String
    public let isBuild: Bool
    public let weekCount: Int
    /// The goal's distance wire name: "5k", "10k", "half", "marathon" or "custom".
    public let distance: String
    public let customDistanceText: String?
    public let raceDate: String?
    public let goalTimeText: String?
    public let startDate: String
    public let endDate: String?
    public let planSummary: String?
    public let legacy: Bool
    public let distanceUnit: String
    public let paceUnit: String
    public let strip: PlanStripView
    public let caps: PlanCapsView?
    public let ladder: PlanLadderView?
    public let weeks: [PlanWeekView]
    public let currentWeekIndex: Int?
}

public struct PlanStripView: Encodable, Sendable, Equatable {
    public let columns: [StripColumnView]
    public let bands: [StripBandView]
    public let todayIndex: Int?
    public let raceIndex: Int?
    public let checkpoints: [StripCheckpointView]
}

/// One week of the strip: planned and completed distance as fractions (0-1) of the strip's top, and its text.
public struct StripColumnView: Encodable, Sendable, Equatable {
    public let weekNumber: Int
    public let plannedFraction: Double
    public let completedFraction: Double
    public let qualityLetters: [String]
    public let plannedText: String
    public let completedText: String
}

public struct StripBandView: Encodable, Sendable, Equatable {
    public let phase: String
    public let from: Int
    public let to: Int
}

public struct StripCheckpointView: Encodable, Sendable, Equatable {
    public let column: Int
    public let weekNumber: Int
    public let fromText: String
    public let toText: String
}

public struct PlanCapsView: Encodable, Sendable, Equatable {
    public let weekNumber: Int
    public let rows: [CapsRowView]
}

/// One caps row: easy (distance and share), a quality zone or (no letter) the long run against its cap.
public struct CapsRowView: Encodable, Sendable, Equatable {
    public let letter: String?
    public let zoneIndex: Int?
    public let easy: Bool
    public let fraction: Double
    public let capFraction: Double?
    public let kmText: String
    public let capKmText: String?
    public let shareText: String?
    /// "under", "at" or "over".
    public let status: String?
}

public struct PlanLadderView: Encodable, Sendable, Equatable {
    public let vdotText: String
    public let unit: String
    public let per400Unit: String
    public let lanes: [LadderLaneView]
    public let ticks: [LadderTickView]
}

public struct LadderLaneView: Encodable, Sendable, Equatable {
    public let letter: String
    public let zoneIndex: Int
    public let from: Double
    public let to: Double
    public let label: String
    public let per400Label: String
}

public struct LadderTickView: Encodable, Sendable, Equatable {
    public let pos: Double
    public let label: String
}

public struct PlanWeekView: Encodable, Sendable, Equatable {
    public let weekNumber: Int
    /// "base", "build", "peak", "taper" or "recovery".
    public let phase: String
    public let danielsPhase: String?
    public let distanceText: String?
    public let tssText: String?
    public let isCurrent: Bool
    public let isRaceWeek: Bool
    public let days: [PlanDayView]
}

public struct PlanDayView: Encodable, Sendable, Equatable {
    /// 1 = Monday ... 7 = Sunday.
    public let day: Int
    public let date: String?
    public let isToday: Bool
    public let sessions: [PlanSessionView]
}

public struct PlanSessionView: Encodable, Sendable, Equatable {
    public let index: Int
    public let rest: Bool
    public let title: String
    public let detailsText: String?
    public let stepsText: String?
    public let paces: [SessionPaceView]
    public let glyph: WorkoutGlyph?
    public let quality: String?
    public let qualityZoneIndex: Int?
    /// "completed", "partial", "missed", "skipped" or "pending".
    public let status: String
    public let progressKey: String?
}

public struct SessionPaceView: Encodable, Sendable, Equatable {
    public let letter: String
    public let zoneIndex: Int
    public let label: String
}

// MARK: - Mapping from the Kotlin objects

private func visual(_ value: Any) -> String {
    StrideEngine.plans.visualWire(value: value)
}

extension WorkoutGlyph {
    init(_ k: StrideEngineKt.ScienceWorkoutGlyph) {
        self.init(
            width: k.width, height: k.height, d: k.d,
            segments: k.segments.map { s in
                GlyphSegment(
                    zone: StrideEngine.plans.segmentZone(segment: s), zoneIndex: s.zoneIndex.int, level: Int(s.level),
                    durationSec: s.durationSec, x: s.x, y: s.y, w: s.w, h: s.h)
            },
            durationSec: k.durationSec)
    }
}

extension SeasonStrip {
    init(_ k: StrideEngineKt.ScienceSeasonStrip) {
        self.init(
            weeks: k.weeks.map { w in
                SeasonStripWeek(
                    weekNumber: Int(w.weekNumber), danielsPhase: w.danielsPhase.map { Bridge.wire($0) },
                    startDate: w.startDate, endDate: w.endDate, plannedKm: w.plannedKm, completedKm: w.completedKm,
                    qualityLetters: w.qualityLetters.map { visual($0) }, isToday: w.isToday, isRaceWeek: w.isRaceWeek)
            },
            bands: k.bands.map { b in
                PhaseBand(phase: Bridge.wire(b.phase), fromWeek: Int(b.fromWeek), toWeek: Int(b.toWeek))
            },
            maxKm: k.maxKm, todayWeek: k.todayWeek.int, raceWeek: k.raceWeek.int)
    }
}

extension WeekIntensityVsCaps {
    init(_ k: StrideEngineKt.ScienceWeekIntensityVsCaps) {
        self.init(
            weekNumber: Int(k.weekNumber), weekKm: k.weekKm,
            zones: k.zones.map { z in
                ZoneVsCap(
                    zone: StrideEngine.plans.capZone(row: z), zoneIndex: Int(z.zoneIndex), km: z.km,
                    sharePct: z.sharePct, sessionKm: z.sessionKm.double, capKm: z.capKm.double,
                    status: z.status.map { visual($0) })
            },
            long: StrideEngine.plans.capsLong(caps: k).map { l in
                LongVsCap(
                    km: l.km, capKm: l.capKm, durationSec: l.durationSec, capSec: l.capSec, status: visual(l.status))
            })
    }
}

extension PaceLadder {
    init(_ k: StrideEngineKt.SciencePaceLadder) {
        self.init(
            vdot: k.vdot, units: visual(k.units), unit: k.unit, per400Unit: k.per400Unit,
            axis: LadderAxis(
                slowSec: k.axis.slowSec, fastSec: k.axis.fastSec,
                ticks: k.axis.ticks.map { LadderTick(sec: $0.sec, label: $0.label, pos: $0.pos) }),
            lanes: k.lanes.map { l in
                PaceLane(
                    zone: StrideEngine.plans.laneZone(lane: l), zoneIndex: Int(l.zoneIndex), slowSec: l.slowSec,
                    fastSec: l.fastSec, label: l.label, per400SlowSec: l.per400SlowSec,
                    per400FastSec: l.per400FastSec, per400Label: l.per400Label, from: l.from, to: l.to)
            })
    }
}

extension PlanView {
    init(_ k: StrideEngineKt.PlanView) {
        self.init(
            summary: k.summary, isBuild: k.isBuild, weekCount: Int(k.weekCount), distance: k.distance,
            customDistanceText: k.customDistanceText, raceDate: k.raceDate, goalTimeText: k.goalTimeText,
            startDate: k.startDate, endDate: k.endDate, planSummary: k.planSummary, legacy: k.legacy,
            distanceUnit: k.distanceUnit, paceUnit: k.paceUnit, strip: PlanStripView(k.strip),
            caps: k.caps.map(PlanCapsView.init), ladder: k.ladder.map(PlanLadderView.init),
            weeks: k.weeks.map(PlanWeekView.init), currentWeekIndex: k.currentWeekIndex.int)
    }
}

extension PlanStripView {
    init(_ k: StrideEngineKt.PlanStripView) {
        self.init(
            columns: k.columns.map { c in
                StripColumnView(
                    weekNumber: Int(c.weekNumber), plannedFraction: c.plannedFraction,
                    completedFraction: c.completedFraction, qualityLetters: c.qualityLetters,
                    plannedText: c.plannedText, completedText: c.completedText)
            },
            bands: k.bands.map { StripBandView(phase: $0.phase, from: Int($0.from), to: Int($0.to)) },
            todayIndex: k.todayIndex.int, raceIndex: k.raceIndex.int,
            checkpoints: k.checkpoints.map { c in
                StripCheckpointView(
                    column: Int(c.column), weekNumber: Int(c.weekNumber), fromText: c.fromText, toText: c.toText)
            })
    }
}

extension PlanCapsView {
    init(_ k: StrideEngineKt.PlanCapsView) {
        self.init(
            weekNumber: Int(k.weekNumber),
            rows: k.rows.map { r in
                CapsRowView(
                    letter: r.letter, zoneIndex: r.zoneIndex.int, easy: r.easy, fraction: r.fraction,
                    capFraction: r.capFraction.double, kmText: r.kmText, capKmText: r.capKmText,
                    shareText: r.shareText, status: r.status)
            })
    }
}

extension PlanLadderView {
    init(_ k: StrideEngineKt.PlanLadderView) {
        self.init(
            vdotText: k.vdotText, unit: k.unit, per400Unit: k.per400Unit,
            lanes: k.lanes.map { l in
                LadderLaneView(
                    letter: l.letter, zoneIndex: Int(l.zoneIndex), from: l.from, to: l.to, label: l.label,
                    per400Label: l.per400Label)
            },
            ticks: k.ticks.map { LadderTickView(pos: $0.pos, label: $0.label) })
    }
}

extension PlanWeekView {
    init(_ k: StrideEngineKt.PlanWeekView) {
        self.init(
            weekNumber: Int(k.weekNumber), phase: k.phase, danielsPhase: k.danielsPhase, distanceText: k.distanceText,
            tssText: k.tssText, isCurrent: k.isCurrent, isRaceWeek: k.isRaceWeek,
            days: k.days.map { d in
                PlanDayView(
                    day: Int(d.day), date: d.date, isToday: d.isToday,
                    sessions: d.sessions.map(PlanSessionView.init))
            })
    }
}

extension PlanSessionView {
    init(_ k: StrideEngineKt.PlanSessionView) {
        self.init(
            index: Int(k.index), rest: k.rest, title: k.title, detailsText: k.detailsText, stepsText: k.stepsText,
            paces: k.paces.map { SessionPaceView(letter: $0.letter, zoneIndex: Int($0.zoneIndex), label: $0.label) },
            glyph: k.glyph.map(WorkoutGlyph.init), quality: k.quality, qualityZoneIndex: k.qualityZoneIndex.int,
            status: k.status, progressKey: k.progressKey)
    }
}

// MARK: - Entry points

extension StrideEngine {
    /// The plan screen as of `today` (YYYY-MM-DD) in `units`; `progress` fills the strip's completed distance and
    /// each session's status (nil: nothing done yet).
    public func planView(_ plan: TrainingPlan, today: String, units: Units, progress: PlanProgress? = nil) throws
        -> PlanView
    {
        PlanView(
            try Bridge.call {
                try Self.plans.planView(
                    plan: plan.ref.value, today: today, imperial: units == .imperial, progress: progress?.ref.value)
            })
    }

    /// A session's glyph from its structured steps (`stepsJSON`: the plan's `steps` array; `optionsJSON`: an optional
    /// `{ width, height }` box). Nil without steps.
    public func workoutGlyph(stepsJSON: String, optionsJSON: String? = nil) throws -> WorkoutGlyph? {
        try Bridge.call { try Self.plans.workoutGlyph(stepsJson: stepsJSON, optsJson: optionsJSON) }
            .map(WorkoutGlyph.init)
    }

    /// The season strip as of `asOf`, with `progress`'s entries.
    public func seasonStrip(_ plan: TrainingPlan, progress: PlanProgress?, asOf: String) throws -> SeasonStrip {
        SeasonStrip(
            try Bridge.call {
                try Self.plans.seasonStrip(plan: plan.ref.value, progress: progress?.ref.value, asOf: asOf)
            })
    }

    /// One week's intensity against the Daniels caps.
    public func weekIntensityVsCaps(_ week: PlanWeek) throws -> WeekIntensityVsCaps {
        WeekIntensityVsCaps(try Bridge.call { try Self.plans.weekIntensityVsCaps(week: week.ref.value) })
    }

    /// The pace ladder at `vdot`.
    public func paceLadder(vdot: Double, units: Units) throws -> PaceLadder {
        PaceLadder(try Bridge.call { try Self.plans.paceLadder(vdot: vdot, imperial: units == .imperial) })
    }

    /// The plan view's accessible summary sentence.
    public func planA11ySummary(_ plan: TrainingPlan, progress: PlanProgress?, asOf: String, units: Units) throws
        -> String
    {
        try Bridge.call {
            try Self.plans.planA11ySummary(
                plan: plan.ref.value, progress: progress?.ref.value, asOf: asOf, imperial: units == .imperial)
        }
    }
}
