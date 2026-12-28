import StrideEngine
import SwiftUI

/// The course as a filled hill profile in the lower part, with the planned pace per split as a stepped line above it
/// (Android `CourseChart`). The engine gives every point as a share of the picture; the words under it say the same.
struct CourseChart: View {
    let course: CoursePicture

    private var hills: String { PacingText.hills(course.lowText, course.highText) }

    private var paces: String? {
        guard let slowest = course.slowestText, let fastest = course.fastestText else { return nil }
        return PacingText.paces(slowest, fastest)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
            ZStack {
                HillShape(hills: course.hills, isFilled: true)
                    .fill(FloodlitColors.track.color)
                HillShape(hills: course.hills, isFilled: false)
                    .stroke(FloodlitColors.textMuted.color, style: StrokeStyle(lineWidth: 2, lineJoin: .round))
                PaceShape(steps: course.pace)
                    .stroke(
                        ChartColors.form.color, style: StrokeStyle(lineWidth: 3, lineCap: .round, lineJoin: .round))
            }
            // A course runs from left to right, also in a right-to-left language, as the numbers do.
            .environment(\.layoutDirection, .leftToRight)
            .frame(height: 168)
            if let paces { legend(paces, ChartColors.form) }
            legend(hills, FloodlitColors.textMuted)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel([hills, paces].compactMap { $0 }.joined(separator: ". "))
        .accessibilityAddTraits(.isImage)
        .accessibilityIdentifier(PacingID.chart)
    }

    private func legend(_ text: String, _ color: ColorToken) -> some View {
        HStack(spacing: FloodlitSpacing.small) {
            Capsule()
                .fill(color.color)
                .frame(width: 16, height: 4)
            CheckInLine(text, isQuiet: true)
        }
    }
}

/// The hills in the lower half of the picture.
private struct HillShape: Shape {
    let hills: [CoursePicture.Hill]
    let isFilled: Bool

    func path(in rect: CGRect) -> Path {
        let foot = rect.minY + rect.height * 0.94
        let room = rect.height * 0.44
        let points = hills.map { CGPoint(x: rect.minX + $0.x * rect.width, y: foot - $0.height * room) }
        guard let first = points.first, let last = points.last else { return Path() }
        var path = Path()
        path.addLines(points)
        if isFilled {
            path.addLine(to: CGPoint(x: last.x, y: rect.maxY))
            path.addLine(to: CGPoint(x: first.x, y: rect.maxY))
            path.closeSubpath()
        }
        return path
    }
}

/// The pace of each split as a step, in the upper part of the picture.
private struct PaceShape: Shape {
    let steps: [CoursePicture.Step]

    func path(in rect: CGRect) -> Path {
        let inset: CGFloat = 3
        let room = rect.height * 0.42 - 2 * inset
        var path = Path()
        var from = rect.minX
        for (index, step) in steps.enumerated() {
            let level = rect.minY + inset + (1 - step.height) * room
            let end = rect.minX + step.end * rect.width
            let start = CGPoint(x: from, y: level)
            if index == 0 { path.move(to: start) } else { path.addLine(to: start) }
            path.addLine(to: CGPoint(x: end, y: level))
            from = end
        }
        return path
    }
}
