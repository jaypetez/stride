import SwiftUI

/// A parallelogram leaning 12 degrees, the brand's lean: the fill of a tag such as `LeanTag`.
struct LeanShape: Shape {
    /// The lean: how far the shape shifts sideways for each point of height.
    static let shift: CGFloat = 0.21

    func path(in rect: CGRect) -> Path {
        let lean = rect.height * Self.shift
        var path = Path()
        path.move(to: CGPoint(x: rect.minX + lean, y: rect.minY))
        path.addLine(to: CGPoint(x: rect.maxX, y: rect.minY))
        path.addLine(to: CGPoint(x: rect.maxX - lean, y: rect.maxY))
        path.addLine(to: CGPoint(x: rect.minX, y: rect.maxY))
        path.closeSubpath()
        return path
    }
}
