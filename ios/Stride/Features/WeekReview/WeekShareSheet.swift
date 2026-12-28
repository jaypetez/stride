import StrideEngine
import SwiftUI
import UIKit

/// The picture of a week that leaves the phone. It is drawn from ``WeekShare`` alone, which holds nothing about the
/// body, a check-in, the plan's changes or a place (ADR 0011).
@MainActor
enum WeekPicture {
    /// Points; three pixels each.
    static let width: CGFloat = 360

    /// The picture, the same whatever the sender's text size and appearance are.
    static func draw(_ share: WeekShare) -> UIImage? {
        let renderer = ImageRenderer(
            content: WeekShareCard(share: share)
                .frame(width: width)
                .environment(\.dynamicTypeSize, .large)
                .environment(\.colorScheme, .dark))
        renderer.scale = 3
        return renderer.uiImage
    }
}

/// A week about to be shared, with its picture drawn once.
struct SharedWeek: Identifiable {
    let share: WeekShare
    let picture: UIImage?
    var id: String { share.weekStart }

    @MainActor
    init(_ share: WeekShare) {
        self.share = share
        picture = WeekPicture.draw(share)
    }
}

/// The picture's one file, in a folder of its own. It is there only while the system's share sheet is open.
struct WeekPictureFile: Identifiable, Equatable {
    let url: URL
    var id: URL { url }

    static var folder: URL {
        FileManager.default.temporaryDirectory.appendingPathComponent("week-images", isDirectory: true)
    }

    /// Writes `png` as `name`, the only file in `folder`.
    static func write(_ png: Data, name: String, in folder: URL = folder) throws -> WeekPictureFile {
        try remove(folder)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let url = folder.appendingPathComponent(name, isDirectory: false)
        try png.write(to: url, options: [.atomic, .completeFileProtectionUnlessOpen])
        return WeekPictureFile(url: url)
    }

    /// Takes away whatever is left of an earlier share.
    static func remove(_ folder: URL = folder) throws {
        if FileManager.default.fileExists(atPath: folder.path) {
            try FileManager.default.removeItem(at: folder)
        }
    }
}

/// What is about to be shared, exactly as it will look, and the button that opens the system's share sheet.
struct WeekShareSheet: View {
    let week: SharedWeek
    @Environment(\.dismiss) private var dismiss
    @State private var failed = false
    @State private var file: WeekPictureFile?

    var body: some View {
        NavigationStack {
            FloodlitPage {
                if let picture = week.picture {
                    Image(uiImage: picture)
                        .resizable()
                        .scaledToFit()
                        .frame(maxWidth: WeekPicture.width)
                        .clipShape(RoundedRectangle(cornerRadius: FloodlitRadius.large))
                        .frame(maxWidth: .infinity)
                        .accessibilityLabel(WeekText.spoken(week.share))
                }
                PageParagraph(failed || week.picture == nil ? WeekText.shareFailed : WeekText.sharePrivacy)
                if week.picture != nil {
                    Button(action: send) {
                        Text(WeekText.shareSend)
                            .frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.floodlit(.primary))
                    .accessibilityIdentifier(WeekID.shareSend)
                }
            }
            .navigationTitle(WeekText.share)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(WeekText.close) { dismiss() }
                }
            }
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(WeekID.shareSheet)
        }
        .presentationDetents([.large])
        .presentationDragIndicator(.visible)
        .sheet(item: $file, onDismiss: finish) { file in
            SystemShareSheet(url: file.url) { self.file = nil }
                .presentationDetents([.medium, .large])
        }
        .onDisappear(perform: finish)
    }

    private func send() {
        guard let png = week.picture?.pngData() else {
            failed = true
            return
        }
        do {
            file = try WeekPictureFile.write(png, name: week.share.fileName)
            failed = false
        } catch {
            failed = true
        }
    }

    private func finish() {
        try? WeekPictureFile.remove()
    }
}

/// The system's share sheet for one file. `done` runs once the chosen app has it, or none was chosen.
private struct SystemShareSheet: UIViewControllerRepresentable {
    let url: URL
    let done: () -> Void

    func makeUIViewController(context: Context) -> UIActivityViewController {
        let controller = UIActivityViewController(activityItems: [url], applicationActivities: nil)
        controller.completionWithItemsHandler = { _, _, _, _ in done() }
        return controller
    }

    func updateUIViewController(_ controller: UIActivityViewController, context: Context) {}
}

/// The picture itself.
struct WeekShareCard: View {
    let share: WeekShare

    var body: some View {
        StrideHero(tag: WeekText.pictureTag) {
            if let first = share.figures.first {
                HeroNumber(value: first.valueText, animatesChanges: false)
            }
            Text(share.headline)
                .font(StrideFont.body(TypeScale.xLarge, weight: .semiBold))
            StatRow(rest)
            if !share.records.isEmpty {
                VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
                    LeanTag(text: WeekText.newRecord)
                    ForEach(share.records, id: \.label) { record in
                        HStack(alignment: .firstTextBaseline) {
                            Text(record.label)
                                .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                            Spacer(minLength: FloodlitSpacing.medium)
                            Text(record.valueText)
                                .font(StrideFont.display(NumeralScale.stat, weight: .semiBold))
                        }
                    }
                }
                .padding(FloodlitSpacing.medium)
                .background(.black.opacity(0.24), in: RoundedRectangle(cornerRadius: FloodlitRadius.medium))
            }
            Text(WeekText.brand)
                .font(StrideFont.body(TypeScale.small, weight: .semiBold))
                .foregroundStyle(FloodlitColors.onHeroMuted.color)
                .frame(maxWidth: .infinity, alignment: .trailing)
        } trailing: {
            Text(WeekText.dates(share.weekStart, share.weekEnd))
                .font(StrideFont.body(TypeScale.small, weight: .semiBold))
        }
        .padding(FloodlitSpacing.medium)
        .background(FloodlitColors.background.color)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(WeekText.spoken(share))
    }

    /// The other figures, and what was kept of the plan.
    private var rest: [StatItem] {
        let kept = share.keptText.map { [StatItem(label: WeekText.kept, value: $0)] } ?? []
        return share.figures.dropFirst().map { StatItem(label: $0.label, value: $0.valueText) } + kept
    }
}
