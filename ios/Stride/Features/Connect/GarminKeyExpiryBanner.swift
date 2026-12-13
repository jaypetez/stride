import SwiftUI

/// Today's key-expiry banner (IOS-033): from 7 days before the Garmin key expires, and once it has expired, it says so
/// with a link to Garmin Connect's key page and one to paste the new key.
struct GarminKeyExpiryBanner: View {
    let reminder: GarminKeyReminder

    var body: some View {
        StrideCard {
            VStack(alignment: .leading, spacing: Spacing.step3) {
                HStack(alignment: .firstTextBaseline, spacing: Spacing.step3) {
                    Image(systemName: reminder.isExpired ? "exclamationmark.triangle" : "clock")
                        .foregroundStyle(BrandColors.dangerText.color)
                        .accessibilityHidden(true)
                    Text(reminder.title)
                        .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                        .foregroundStyle(BrandColors.text.color)
                        .accessibilityAddTraits(.isHeader)
                }
                Text(reminder.detail)
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(BrandColors.text.color)
                if let url = GarminConnectLinks.keyPage {
                    Link(destination: url) {
                        Label(GarminConnectText.openGarmin, systemImage: "arrow.up.right.square")
                    }
                    .buttonStyle(.strideOutlined)
                    .accessibilityIdentifier(GarminConnectID.openGarmin)
                }
                NavigationLink(value: Route.connectGarmin) {
                    Text(GarminConnectText.pasteNewKey)
                }
                .buttonStyle(.strideText)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(GarminConnectID.banner)
    }
}

/// Reads the stored key's expiry each time Today appears and shows ``GarminKeyExpiryBanner`` when it is due; nothing
/// otherwise. It never reads the Keychain in the unit-test host.
struct GarminKeyExpiryCheck: View {
    @State private var reminder: GarminKeyReminder?

    var body: some View {
        Group {
            if let reminder {
                GarminKeyExpiryBanner(reminder: reminder)
            } else {
                // Something with a frame, so the check runs on appear even when there is no banner.
                Color.clear.frame(height: 0)
            }
        }
        .onAppear(perform: check)
    }

    private func check() {
        guard !AppServices.isTestHost else { return }
        let store = GarminConnectionStore(secrets: KeychainSecretStore(), preferences: SyncPreferences())
        guard let connection = try? store.load() else { return }
        reminder = GarminKeyReminder(connection: connection, today: AppServices.clock.today)
    }
}

#Preview {
    let connection = GarminConnection(hasKey: true, keyExpiry: "2026-12-15", keyRejected: false, keyLost: false)
    NavigationStack {
        if let reminder = GarminKeyReminder(connection: connection, today: "2026-12-10") {
            GarminKeyExpiryBanner(reminder: reminder)
                .padding()
        }
    }
}
