import SwiftUI
import UIKit

/// The moment picked on a chart. Give one scrubber to several charts and they all show the same moment; read `index`
/// to move a map marker or change a header:
///
///     @State private var scrubber = ChartScrubber()
///
///     LineChart(series: [pace], ..., scrubber: scrubber)
///     LineChart(series: [heartRate], ..., scrubber: scrubber)
///     RouteMap(marker: scrubber.index.map { route[$0] })
///
/// The charts must have the same samples: `index` counts them from the first. It stays picked after the finger lifts.
@MainActor
@Observable
final class ChartScrubber {
    /// The picked sample, nil when nothing is picked.
    var index: Int?

    init(index: Int? = nil) {
        self.index = index
    }

    /// The picked sample of a chart with `count` samples, nil if it has no such sample.
    func picked(of count: Int) -> Int? {
        index.flatMap { (0..<count).contains($0) ? $0 : nil }
    }

    /// Picks the sample under a finger that is `share` of the way along the chart.
    func pick(at share: CGFloat, of count: Int, inSlots: Bool = false) {
        guard count > 0 else { return }
        let nearest = SamplePlaces.nearest(to: share, of: count, inSlots: inSlots)
        if index != nearest {
            index = nearest
        }
    }

    /// Picks the sample under a tap, or lets go of it if the tap is within `reach` (a share of the chart) of it.
    /// With `inSlots` a tap anywhere on the picked bar lets go of it.
    func tap(at share: CGFloat, of count: Int, reach: CGFloat, inSlots: Bool = false) {
        let place = picked(of: count).map { SamplePlaces.along($0, of: count, inSlots: inSlots) }
        if let place, abs(place - share) <= (inSlots ? max(reach, 0.5 / CGFloat(count)) : reach) {
            index = nil
        } else {
            pick(at: share, of: count, inSlots: inSlots)
        }
    }

    /// One step back (-1) or on (1); when nothing is picked, from `latest`, the sample VoiceOver reads then. In a long
    /// series a step is one hundredth of it, so that VoiceOver and the arrow keys can cross the chart, but it never
    /// passes one of `stops`, the chart's marks.
    func step(_ direction: Int, of count: Int, from latest: Int, stops: [Int] = []) {
        guard count > 0 else { return }
        let start = picked(of: count) ?? min(max(latest, 0), count - 1)
        let size = (count + 99) / 100
        let end = min(max(start + direction * size, 0), count - 1)
        let passed = stops.filter { direction > 0 ? $0 > start && $0 < end : $0 < start && $0 > end }
        index = (direction > 0 ? passed.min() : passed.max()) ?? end
    }

    /// Lets go of the picked sample. False if a chart with `count` samples has none picked.
    func letGo(of count: Int) -> Bool {
        guard picked(of: count) != nil else { return false }
        index = nil
        return true
    }
}

/// What a finger or a keyboard moves a scrubber with, over a chart's plot. Vertical drags still scroll the page.
struct ScrubSurface: View {
    let scrubber: ChartScrubber
    let count: Int
    /// The sample a step starts from before anything is picked.
    let latest: Int
    /// The samples a step does not pass.
    let stops: [Int]
    /// The samples are bars, each in the middle of its slot.
    var inSlots = false

    /// Tapping this near to the picked sample lets it go, in points.
    private static let reach: CGFloat = 12
    /// A long series does not buzz on every sample: at most this many ticks from one end to the other.
    private static let mostTicks = 40

    @State private var width: CGFloat = 1
    @State private var ticks = 0
    @State private var lastTick: Int?
    @State private var isFocusedByTouch = false
    @FocusState private var isFocused: Bool

    var body: some View {
        Color.clear
            .contentShape(Rectangle())
            .onGeometryChange(for: CGFloat.self) { geometry in
                geometry.size.width
            } action: { newWidth in
                width = max(newWidth, 1)
            }
            .onTapGesture { location in
                scrubber.tap(at: location.x / width, of: count, reach: Self.reach / width, inSlots: inSlots)
                ticks += 1
                // With a keyboard at hand, the arrow keys go on from where you tapped.
                isFocusedByTouch = true
                isFocused = true
            }
            .gesture(SidewaysDrag { drag(to: $0 / width) })
            .focusable(count > 1)
            .focused($isFocused)
            .focusEffectDisabled()
            .onKeyPress(keys: [.leftArrow, .rightArrow, .escape], phases: [.down, .repeat]) { press in
                handle(press.key)
            }
            .onChange(of: isFocused) { _, focused in
                if !focused {
                    isFocusedByTouch = false
                }
            }
            .overlay {
                if isFocused && !isFocusedByTouch {
                    RoundedRectangle(cornerRadius: FloodlitRadius.small)
                        .strokeBorder(BrandColors.focus.color, lineWidth: 2)
                        .padding(-FloodlitSpacing.xSmall)
                }
            }
            .strideHaptic(.tick, trigger: ticks)
    }

    private func drag(to share: CGFloat) {
        scrubber.pick(at: share, of: count, inSlots: inSlots)
        guard let index = scrubber.index else { return }
        if abs(index - (lastTick ?? -count)) >= max(count / Self.mostTicks, 1) {
            lastTick = index
            ticks += 1
        }
    }

    private func handle(_ key: KeyEquivalent) -> KeyPress.Result {
        // With nothing to let go of, Escape is for the sheet or the page around the chart.
        if key == .escape && !scrubber.letGo(of: count) {
            return .ignored
        }
        isFocusedByTouch = false
        if key != .escape {
            scrubber.step(key == .leftArrow ? -1 : 1, of: count, from: latest, stops: stops)
        }
        return .handled
    }
}

/// A drag that starts sideways. Any other drag is left to the page, so a chart never stops it from scrolling; SwiftUI's
/// own `DragGesture` would.
private struct SidewaysDrag: UIGestureRecognizerRepresentable {
    /// Gets the finger's x in the view.
    let onMove: (CGFloat) -> Void

    func makeCoordinator(converter: CoordinateSpaceConverter) -> Referee {
        Referee()
    }

    func makeUIGestureRecognizer(context: Context) -> UIPanGestureRecognizer {
        let pan = UIPanGestureRecognizer()
        pan.maximumNumberOfTouches = 1
        pan.delegate = context.coordinator
        return pan
    }

    func handleUIGestureRecognizerAction(_ recognizer: UIPanGestureRecognizer, context: Context) {
        if recognizer.state == .began || recognizer.state == .changed {
            onMove(context.converter.localLocation.x)
        }
    }

    final class Referee: NSObject, UIGestureRecognizerDelegate {
        func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
            guard let pan = gestureRecognizer as? UIPanGestureRecognizer else { return true }
            let speed = pan.velocity(in: pan.view)
            return abs(speed.x) > abs(speed.y)
        }

        /// The page's scrolling waits until this drag has turned out not to be sideways. The swipe back from the
        /// screen's edge does not wait.
        func gestureRecognizer(
            _ gestureRecognizer: UIGestureRecognizer,
            shouldBeRequiredToFailBy otherGestureRecognizer: UIGestureRecognizer
        ) -> Bool {
            otherGestureRecognizer is UIPanGestureRecognizer
                && !(otherGestureRecognizer is UIScreenEdgePanGestureRecognizer)
        }
    }
}
