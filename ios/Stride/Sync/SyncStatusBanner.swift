import SwiftUI

/// Accessibility identifiers shared with the UI tests.
enum SyncStatusID {
    static let banner = "sync.status"
    static let syncNow = "sync.now"
}

/// What the sync status says: words only, no numbers of the engine's (Today and You, IOS-032).
struct SyncStatusText: Equatable {
    enum Tone: Equatable {
        case neutral
        case working
        case problem
    }

    let title: String
    let detail: String
    let systemImage: String
    let tone: Tone

    /// iOS schedules background refreshes itself; the UI says so rather than promising a time.
    static let backgroundNote = "Stride also syncs in the background about once a day. iOS decides exactly when."

    init(title: String, detail: String, systemImage: String, tone: Tone) {
        self.title = title
        self.detail = detail
        self.systemImage = systemImage
        self.tone = tone
    }

    /// The text for `progress`; `lastSync` is when the last sync succeeded, if ever.
    init(progress: SyncProgress, lastSync: Date?) {
        switch progress {
        case .running(let phase, let done, let total):
            let step = total > 1 ? " (\(done + 1) of \(total))" : ""
            self.init(
                title: "Syncing", detail: phase.label + step, systemImage: "arrow.triangle.2.circlepath",
                tone: .working)
        case .failed(let failure):
            self.init(
                title: "Sync stopped", detail: failure.message, systemImage: "exclamationmark.triangle", tone: .problem)
        case .succeeded(_, let added):
            let detail = added == 1 ? "1 new run." : added == 0 ? "No new runs." : "\(added) new runs."
            self.init(title: "Up to date", detail: detail, systemImage: "checkmark.circle", tone: .neutral)
        case .idle:
            let detail = lastSync == nil ? "Not synced yet." : "Synced before."
            self.init(title: "Garmin sync", detail: detail, systemImage: "arrow.triangle.2.circlepath", tone: .neutral)
        }
    }
}

/// The sync status card for Today and You: progress, the last failure (it persists across launches), when the last
/// sync succeeded, the background-sync note, and an optional "Sync now" button.
struct SyncStatusBanner: View {
    let progress: SyncProgress
    let lastSync: Date?
    var syncNow: (() -> Void)?

    private var text: SyncStatusText { SyncStatusText(progress: progress, lastSync: lastSync) }

    private var tint: Color {
        switch text.tone {
        case .neutral:
            BrandColors.textMuted.color
        case .working:
            BrandColors.accentText.color
        case .problem:
            BrandColors.dangerText.color
        }
    }

    var body: some View {
        StrideCard {
            VStack(alignment: .leading, spacing: Spacing.step2) {
                HStack(spacing: Spacing.step2) {
                    if progress.isRunning {
                        ProgressView()
                    } else {
                        Image(systemName: text.systemImage).foregroundStyle(tint).accessibilityHidden(true)
                    }
                    Text(text.title)
                        .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                        .foregroundStyle(BrandColors.text.color)
                }
                Text(text.detail)
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(text.tone == .problem ? tint : BrandColors.textMuted.color)
                if let lastSync {
                    // Formatted once, not `Text(_:style: .relative)`: a live relative date redraws every second, and
                    // a screen that never settles makes the accessibility audit time out.
                    Text("Last synced \(lastSync.formatted(.relative(presentation: .named)))")
                        .font(StrideFont.body(TypeScale.small))
                        .foregroundStyle(BrandColors.textMuted.color)
                }
                Text(SyncStatusText.backgroundNote)
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(BrandColors.textMuted.color)
                if let syncNow {
                    Button("Sync now", action: syncNow)
                        .disabled(progress.isRunning)
                        .accessibilityIdentifier(SyncStatusID.syncNow)
                }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(SyncStatusID.banner)
    }
}

#Preview {
    VStack {
        SyncStatusBanner(progress: .running(.importing, done: 2, total: 6), lastSync: nil)
        SyncStatusBanner(progress: .failed(.keyInvalid), lastSync: .now.addingTimeInterval(-3_600)) {}
    }
    .padding()
}
