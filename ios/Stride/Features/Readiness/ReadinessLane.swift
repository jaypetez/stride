import StrideEngine
import SwiftUI

/// One signal against the runner's own normal range, on Today's card and on the readiness page (Android `SignalLane`).
struct ReadinessLane: View {
    let signal: ReadinessSignalModel
    /// The word for it, always shown.
    let status: String

    var body: some View {
        let band = ReadinessScreenModel.normalBand
        RangeLane(
            label: TodayText.signal(signal.id),
            // "4 h 0 min (…)": the lane has room for the reading alone.
            valueText: signal.value?.split(separator: "(").first.map { $0.trimmingCharacters(in: .whitespaces) }
                ?? TodayText.noReading,
            status: status,
            // The engine places the value on its own track; the lane draws the same band and dot.
            scale: signal.trackPosition.map {
                RangeLaneScale(value: $0, low: band.lowerBound, high: band.upperBound)
            },
            tone: signal.status == .normal ? .positive : signal.status == .strained ? .caution : .neutral)
    }
}

extension ReadinessSignalModel {
    /// The word for it, or how far the normal range is learned.
    var word: String { progress.map { TodayText.learning($0) } ?? statusWord }
}

extension ReadinessSignalModel.Signal {
    /// The metric page behind a signal; nil when it has none (Android `ReadinessSignalId.metric`).
    var metric: MetricId? {
        switch self {
        case .restingHr: .restingHr
        case .hrv: .hrv
        case .sleep: .sleep
        case .load: .fatigue
        case .selfReport: nil
        }
    }
}
