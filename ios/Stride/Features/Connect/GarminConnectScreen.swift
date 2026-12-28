import SwiftUI

/// Accessibility identifiers shared with the UI tests.
enum GarminConnectID {
    static let keyField = "connect.key"
    static let showKey = "connect.showKey"
    static let connect = "connect.connect"
    static let error = "connect.error"
    static let expiry = "connect.expiry"
    static let openGarmin = "connect.openGarmin"
    static let disconnect = "connect.disconnect"
    static let done = "connect.done"
    static let rejected = "connect.rejected"
    static let keyLost = "connect.keyLost"
    static let status = "connect.status"
    static let banner = "connect.expiryBanner"

    static func lifetime(_ lifetime: GarminKeyLifetime) -> String { "connect.lifetime.\(lifetime.rawValue)" }
}

/// The `connectGarmin` route (IOS-033): Connect Garmin on the app's live services, the Keychain and the app's clock.
/// After a key is saved, the shared sync controller schedules the daily sync and runs the first one.
struct GarminConnectRoute: View {
    /// Syncs a key that is there already (the first start's Connect button).
    var syncsKeyFound = false

    @Environment(SyncController.self) private var sync: SyncController?
    @State private var model: GarminConnectModel?

    var body: some View {
        Group {
            if let model {
                GarminConnectScreen(model: model)
            } else {
                Color.clear
            }
        }
        .onAppear {
            guard model == nil else { return }
            let secrets = KeychainSecretStore()
            let sync = sync
            model = GarminConnectModel(
                client: URLSessionGarminClient(secrets: secrets),
                store: GarminConnectionStore(secrets: secrets, preferences: SyncPreferences()),
                clock: AppServices.clock, syncsKeyFound: syncsKeyFound,
                startSync: {
                    // Not tied to this screen: the first sync keeps going when the user leaves it.
                    Task { _ = await sync?.syncOnLaunch() }
                })
        }
    }
}

/// Connect Garmin: the problem banners, the connected card, the setup steps and the key form, scrolling, with the
/// disconnect confirmation.
struct GarminConnectScreen: View {
    @Bindable var model: GarminConnectModel

    var body: some View {
        content
            .background(BrandColors.background.color.ignoresSafeArea())
            .navigationTitle(GarminConnectText.title)
            .navigationBarTitleDisplayMode(.inline)
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(Route.connectGarmin.screenID)
            .onAppear { model.reload() }
            .alert(GarminConnectText.disconnectTitle, isPresented: $model.showDisconnect) {
                Button(GarminConnectText.disconnect, role: .destructive) {
                    Task { await model.disconnect() }
                }
                Button(GarminConnectText.cancel, role: .cancel) {}
            } message: {
                Text(GarminConnectText.disconnectText)
            }
    }

    @ViewBuilder private var content: some View {
        switch model.load {
        case .loading:
            ProgressView()
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        case .failed:
            GarminConnectLoadFailed { model.reload() }
        case .loaded:
            ScrollView {
                GarminConnectContent(model: model)
                    .padding(Spacing.step5)
            }
        }
    }
}

/// The screen's cards, unscrolled, so snapshots can show all of them.
struct GarminConnectContent: View {
    let model: GarminConnectModel
    @Environment(SyncController.self) private var sync: SyncController?
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step5) {
            if model.isRejected {
                GarminProblemCard(
                    title: GarminConnectText.rejectedTitle, text: GarminConnectText.rejectedText,
                    identifier: GarminConnectID.rejected)
            }
            if model.isKeyLost {
                GarminProblemCard(
                    title: GarminConnectText.keyLostTitle, text: GarminConnectText.keyLostText,
                    identifier: GarminConnectID.keyLost)
            }
            if model.isConnected {
                GarminConnectedCard(model: model) { dismiss() }
                if let sync {
                    SyncStatusBanner(
                        progress: sync.progress,
                        lastSync: sync.lastSyncEpochSec.map { Date(timeIntervalSince1970: TimeInterval($0)) })
                }
            }
            // The key form shows its own errors; otherwise (a failed disconnect) show them here.
            if let error = model.error, !model.needsNewKey {
                GarminErrorText(message: error.message)
            }
            if model.needsNewKey {
                GarminSetupSteps()
                GarminKeyForm(model: model)
            }
            Text(GarminConnectText.storageNote)
                .font(StrideFont.body(TypeScale.small))
                .foregroundStyle(BrandColors.textMuted.color)
            Text(GarminConnectText.attribution)
                .font(StrideFont.body(TypeScale.small))
                .foregroundStyle(BrandColors.textMuted.color)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// The connection could not be read: say so and offer "Try again".
struct GarminConnectLoadFailed: View {
    let retry: () -> Void

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Spacing.step4) {
                Text(GarminConnectText.loadErrorTitle)
                    .font(StrideFont.body(TypeScale.large, weight: .semiBold))
                    .foregroundStyle(BrandColors.text.color)
                    .accessibilityAddTraits(.isHeader)
                Text(GarminConnectText.loadErrorMessage)
                    .font(StrideFont.body(TypeScale.medium))
                    .foregroundStyle(BrandColors.textMuted.color)
                Button(GarminConnectText.tryAgain, action: retry)
                    .buttonStyle(.stridePrimary)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(Spacing.step5)
        }
    }
}

#Preview {
    NavigationStack {
        GarminConnectScreen(
            model: GarminConnectModel(
                client: URLSessionGarminClient(secrets: InMemorySecretStore()),
                store: GarminConnectionStore(secrets: InMemorySecretStore(), preferences: SyncPreferences()),
                clock: .system))
    }
}
