// THROWAWAY spike (ADR 0012): a placeholder target so the package has a library to build.
import StrideEngineSwift

public enum SwiftExportKit {
    public static func thresholdSecPerKm(vdot: Double) -> Double {
        danielsPaces(vdot: vdot).threshold.secPerKm
    }
}
