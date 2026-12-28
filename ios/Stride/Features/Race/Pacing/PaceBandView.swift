import CoreTransferable
import StrideEngine
import SwiftUI
import UniformTypeIdentifiers

/// The band to print or keep on the lock screen (Android `PaceBand`): dark on white in both themes, at a fixed text
/// size, so the shared picture is always the same and reads in black and white.
struct PaceBandView: View {
    static let width: CGFloat = 240

    let band: PaceBand

    /// The brand's dark ink, the same in both themes.
    private var ink: Color { BrandColors.onAccent.color }

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(band.title)
                .font(StrideFont.display(NumeralScale.metric, weight: .bold))
                .lineLimit(2)
                .minimumScaleFactor(0.5)
            Text(band.strategyText)
                .font(StrideFont.body(TypeScale.small))
            ForEach(band.rows.indices, id: \.self) { index in
                Rectangle()
                    .fill(ink.opacity(0.25))
                    .frame(height: 1)
                HStack {
                    Text(band.rows[index].label)
                        .font(StrideFont.body(TypeScale.medium))
                    Spacer(minLength: FloodlitSpacing.small)
                    Text(band.rows[index].timeText)
                        .font(StrideFont.display(NumeralScale.row, weight: .bold))
                        .monospacedDigit()
                }
            }
            Text(PacingText.bandEstimate)
                .font(StrideFont.body(TypeScale.xSmall))
        }
        .foregroundStyle(ink)
        .padding(FloodlitSpacing.large)
        .frame(width: Self.width, alignment: .leading)
        .background(Color.white)
        .environment(\.dynamicTypeSize, .large)
        .environment(\.colorScheme, .light)
        .accessibilityElement(children: .combine)
    }
}

/// The band's picture for the share sheet. It is drawn only when something takes it, and never written to a file.
struct PaceBandPicture: Transferable, Equatable, Sendable {
    let band: PaceBand

    struct NotDrawn: Error {}

    static var transferRepresentation: some TransferRepresentation {
        DataRepresentation(exportedContentType: .png) { picture in try await picture.png() }
            .suggestedFileName("pace-band.png")
    }

    @MainActor
    func png() throws -> Data {
        let renderer = ImageRenderer(content: PaceBandView(band: band))
        renderer.scale = 3
        renderer.isOpaque = true
        guard let data = renderer.uiImage?.pngData() else { throw NotDrawn() }
        return data
    }
}

/// The band with its two ways to share it. The share sheet prints it too.
struct PaceBandCard: View {
    let band: PaceBand
    /// The same band as text.
    let text: String

    var body: some View {
        FloodlitCard(title: PacingText.band, subtitle: PacingText.bandHelp) {
            PaceBandView(band: band)
                .frame(maxWidth: .infinity)
                .accessibilityIdentifier(PacingID.band)
            FlowRows(spacing: FloodlitSpacing.small) {
                ShareLink(item: PaceBandPicture(band: band), preview: SharePreview(PacingText.band)) {
                    Label(PacingText.sharePicture, systemImage: "photo")
                }
                .accessibilityIdentifier(PacingID.sharePicture)
                ShareLink(item: "\(text)\n\(PacingText.bandEstimate)", preview: SharePreview(PacingText.band)) {
                    Label(PacingText.shareText, systemImage: "square.and.arrow.up")
                }
                .accessibilityIdentifier(PacingID.shareText)
            }
            .buttonStyle(.floodlit(.tonal))
        }
    }
}
