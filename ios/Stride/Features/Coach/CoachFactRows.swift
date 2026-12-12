import StrideEngine
import SwiftUI

/// The "What Stride sends" rows: the engine's FACTS values with their labels, one row per value sent. Shown on the
/// coach screen and on the consent screen, from the same lines.
struct CoachFactRows: View {
    let lines: [CoachFactLine]

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step3) {
            ForEach(lines.indices, id: \.self) { index in
                row(lines[index])
            }
        }
    }

    private func row(_ line: CoachFactLine) -> some View {
        ViewThatFits(in: .horizontal) {
            HStack(alignment: .firstTextBaseline, spacing: Spacing.step3) {
                label(line)
                    .frame(maxWidth: .infinity, alignment: .leading)
                value(line)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            VStack(alignment: .leading, spacing: Spacing.step1) {
                label(line)
                value(line)
            }
        }
        .accessibilityElement(children: .combine)
    }

    private func label(_ line: CoachFactLine) -> some View {
        Text(line.label)
            .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
            .foregroundStyle(BrandColors.text.color)
    }

    private func value(_ line: CoachFactLine) -> some View {
        Text(line.text)
            .font(StrideFont.body(TypeScale.medium))
            .foregroundStyle(BrandColors.text.color)
            .fixedSize(horizontal: false, vertical: true)
    }
}
