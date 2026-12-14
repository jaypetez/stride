import Foundation

/// Connect Garmin's words (IOS-033), from the `Connect` String Catalog (`Connect.xcstrings`): the copy of Android's
/// `feature/connect` strings, in plain words and sentence case. Dates come from ``GarminKeyDates``.
enum GarminConnectText {
    private static func text(_ value: String.LocalizationValue) -> String {
        String(localized: value, table: "Connect")
    }

    /// A long sentence: its key is split into parts only to keep the lines short.
    private static func text(joining parts: String...) -> String {
        String(localized: String.LocalizationValue(stringLiteral: parts.joined()), table: "Connect")
    }

    // MARK: Screen

    static var title: String { text("Connect Garmin") }
    static var attribution: String {
        text(
            joining: "Activity and health data provided by Garmin Connect. ",
            "Garmin and Garmin Connect are trademarks of Garmin Ltd. or its subsidiaries.")
    }
    static var storageNote: String {
        text("Your key is stored in the Keychain on this device and is only ever sent to Garmin.")
    }
    static var loadErrorTitle: String { text("Couldn't load this screen") }
    static var loadErrorMessage: String { text("Stride couldn't read your Garmin connection. Try again.") }
    static var tryAgain: String { text("Try again") }

    // MARK: Problems

    static var rejectedTitle: String { text("Garmin rejected your key") }
    static var rejectedText: String {
        text(
            joining: "Sync has stopped. The key may have expired or been deleted. ",
            "Create a new key in Garmin Connect and paste it below.")
    }
    static var keyLostTitle: String { text("Re-enter your Garmin key") }
    static var keyLostText: String {
        text(
            joining: "Stride could not find your saved key on this device, so it was removed. ",
            "Paste your Garmin key again to resume sync.")
    }

    // MARK: Connected

    static var garminConnect: String { text("Garmin Connect") }
    static var statusConnected: String { text("Connected") }
    static var statusExpiringSoon: String { text("Expiring soon") }
    static var statusExpired: String { text("Expired") }
    static var expiryUnset: String { text("Key expiry not set.") }
    static func expiredOn(_ day: String) -> String { text("Your key expired on \(day).") }
    static var expiresToday: String { text("Your key expires today.") }
    static func expiresOn(_ day: String, days: Int) -> String {
        days == 1 ? text("Key expires on \(day) (in 1 day).") : text("Key expires on \(day) (in \(days) days).")
    }
    static var expiringHint: String {
        text("Create a new key in Garmin Connect before it expires and paste it below to keep syncing.")
    }
    static var disconnect: String { text("Disconnect") }
    static var done: String { text("Done") }

    // MARK: Steps

    static var stepsTitle: String { text("Get your Garmin Personal API key") }
    static var steps: [String] {
        [
            text("Open Garmin Connect in your browser and sign in."),
            text("Go to Settings, then Personal API."),
            text("Create a key and choose how long it lasts: 30, 90 or 180 days, or 1 year."),
            text("Copy the key straight away. Garmin shows it only once."),
            text("Paste it below, check the expiry date and tap Connect."),
        ]
    }
    static var openGarmin: String { text("Open Garmin Connect") }

    // MARK: Key form

    static var pasteKey: String { text("Paste your key") }
    static var pasteNewKey: String { text("Paste a new key") }
    static var keyLabel: String { text("Personal API key") }
    static var showKey: String { text("Show key") }
    static var hideKey: String { text("Hide key") }
    static var lifetimeTitle: String { text("Key lifetime you chose in Garmin Connect") }
    static var lifetime30: String { text("30 days") }
    static var lifetime90: String { text("90 days") }
    static var lifetime180: String { text("180 days") }
    static var lifetime365: String { text("1 year") }
    static func expires(_ day: String) -> String { text("Expires \(day)") }
    static var change: String { text("Change") }
    static var changeExpiry: String { text("Change the expiry date") }
    static var expiryPickerTitle: String { text("Key expiry") }
    static var cancel: String { text("Cancel") }
    static var connect: String { text("Connect") }
    static var connecting: String { text("Connecting to Garmin") }

    // MARK: Disconnect

    static var disconnectTitle: String { text("Disconnect Garmin?") }
    static var disconnectText: String { text("Stride removes your key from this device and stops syncing.") }

    // MARK: Errors

    static var errorEmpty: String { text("Paste your Garmin Personal API key first.") }
    static var errorInvalid: String {
        text("Garmin didn't accept this key. Check that you copied all of it, or create a new key and try again.")
    }
    static var errorNetwork: String { text("Couldn't reach Garmin. Check your internet connection and try again.") }
    static var errorRateLimited: String { text("Garmin is busy right now. Wait a minute and try again.") }
    static func errorServer(_ code: Int) -> String { text("Garmin had a problem (HTTP \(code)). Try again later.") }
    static func errorHttp(_ code: Int) -> String {
        text("Garmin returned an unexpected error (HTTP \(code)). Try again later.")
    }
    static var errorSaveFailed: String { text("Something went wrong on this device. Please try again.") }
    static var errorParse: String { text("Garmin sent a reply Stride couldn't read. Try again later.") }

    // MARK: Today banner

    static var bannerExpiredTitle: String { text("Your Garmin key has expired") }
    static var bannerTodayTitle: String { text("Your Garmin key expires today") }
    static func bannerSoonTitle(days: Int) -> String {
        days == 1 ? text("Your Garmin key expires tomorrow") : text("Your Garmin key expires in \(days) days")
    }
    static func bannerExpiredDetail(_ day: String) -> String {
        text("It expired on \(day) and sync has stopped. Create a new key in Garmin Connect and paste it in Stride.")
    }
    static func bannerSoonDetail(_ day: String) -> String {
        text("It expires on \(day). Create a new key in Garmin Connect and paste it in Stride to keep syncing.")
    }
}
