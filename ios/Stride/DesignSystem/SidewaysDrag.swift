import SwiftUI
import UIKit

/// A drag that starts sideways: along a chart, or to turn a page. Any other drag is left to the page, so it still
/// scrolls; SwiftUI's own `DragGesture` would stop it. Once it has begun, a link under the finger does not open.
struct SidewaysDrag: UIGestureRecognizerRepresentable {
    /// Gets the finger's x in the view.
    var onMove: (CGFloat) -> Void = { _ in }
    /// Gets how far the finger went sideways when it lifts, right positive.
    var onEnd: (CGFloat) -> Void = { _ in }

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
        } else if recognizer.state == .ended {
            onEnd(recognizer.translation(in: recognizer.view).x)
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
