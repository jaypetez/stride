// THROWAWAY spike (ADR 0012). The app-side wrapper: Swift types over the Kotlin facade. It does no
// maths; every number comes from the Kotlin engine.
import StrideEngineSpike

public struct Pace: Equatable, Sendable {
    public let zone: String
    public let secPerKm: Double
    public let secPerMile: Double
    public let secPer400: Double
}

public struct Split: Equatable, Sendable {
    public let zone: String
    public let distance: String
    public let seconds: Int
}

public enum Engine {
    /// Daniels Table 5.2 paces from the shared Kotlin engine.
    public static func paces(vdot: Double) throws -> (vdot: Double, paces: [Pace], splits: [Split]) {
        let p = try StrideEngine.shared.paces(vdot: vdot)
        return (
            p.vdot,
            p.rows.map { Pace(zone: $0.zone, secPerKm: $0.secPerKm, secPerMile: $0.secPerMile, secPer400: $0.secPer400) },
            p.splits.map { Split(zone: $0.zone, distance: $0.distance, seconds: Int($0.seconds)) }
        )
    }
}
