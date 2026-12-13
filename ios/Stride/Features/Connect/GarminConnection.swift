import Foundation

/// Where Garmin Personal API keys are created (docs/garmin/personal-api.md), as Android's `GARMIN_KEY_URL`.
enum GarminConnectLinks {
    static let keyPage = URL(string: "https://connect.garmin.com/app/settings/personalApiToken")
}

/// The Personal API key lifetimes Garmin offers (Android `KeyLifetime`).
enum GarminKeyLifetime: String, CaseIterable, Sendable, Identifiable {
    case days30
    case days90
    case days180
    case year1

    var id: String { rawValue }

    var label: String {
        switch self {
        case .days30: GarminConnectText.lifetime30
        case .days90: GarminConnectText.lifetime90
        case .days180: GarminConnectText.lifetime180
        case .year1: GarminConnectText.lifetime365
        }
    }

    /// The day a key created on `today` (`YYYY-MM-DD`) expires; `today` itself when it does not parse.
    func expiry(from today: String) -> String {
        switch self {
        case .days30: GarminKeyDates.adding(.day, 30, to: today) ?? today
        case .days90: GarminKeyDates.adding(.day, 90, to: today) ?? today
        case .days180: GarminKeyDates.adding(.day, 180, to: today) ?? today
        case .year1: GarminKeyDates.adding(.year, 1, to: today) ?? today
        }
    }
}

/// Calendar days (`YYYY-MM-DD`) for the key's expiry: calendar presentation only, never a training number.
enum GarminKeyDates {
    private static let style = Date.ISO8601FormatStyle(timeZone: .gmt).year().month().day().dateSeparator(.dash)
    private static let calendar: Calendar = {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = .gmt
        return calendar
    }()

    /// Midnight UTC of a `YYYY-MM-DD` day; nil for anything else.
    static func date(_ day: String) -> Date? {
        guard let date = try? Date(day, strategy: style), date.formatted(style) == day else { return nil }
        return date
    }

    /// The UTC calendar day of `date`.
    static func day(_ date: Date) -> String {
        date.formatted(style)
    }

    /// The day `value` `component`s after `day`.
    static func adding(_ component: Calendar.Component, _ value: Int, to day: String) -> String? {
        guard let start = date(day), let end = calendar.date(byAdding: component, value: value, to: start) else {
            return nil
        }
        return Self.day(end)
    }

    /// Whole days from `start` to `end`: negative when `end` is earlier.
    static func days(from start: String, to end: String) -> Int? {
        guard let from = date(start), let until = date(end) else { return nil }
        return calendar.dateComponents([.day], from: from, to: until).day
    }

    /// "10 Dec 2026" (en-GB) / "Dec 10, 2026" (en-US), as Android's `Format.dayWithYear`; the text itself when it is
    /// not a day.
    static func display(_ day: String, locale: Locale = .current) -> String {
        guard let date = date(day) else { return day }
        var format = Date.FormatStyle(locale: locale, timeZone: .gmt).day().month(.abbreviated).year()
        format.calendar = calendar
        return date.formatted(format)
    }
}

/// What the device holds for Garmin (Android `GarminConnection` plus `garminKeyRejected`).
struct GarminConnection: Equatable, Sendable {
    /// A key is in the Keychain.
    var hasKey: Bool
    /// The expiry day the user chose, `YYYY-MM-DD`.
    var keyExpiry: String?
    /// Garmin rejected the stored key during a sync.
    var keyRejected: Bool
    /// A key was saved on this device but the Keychain no longer has it.
    var keyLost: Bool

    static let disconnected = GarminConnection(hasKey: false, keyExpiry: nil, keyRejected: false, keyLost: false)
}

/// Reads and writes the Garmin key: the key and its expiry in the Keychain (``SecretStore``), the flags in
/// ``SyncPreferences``. The calls are synchronous and brief.
struct GarminConnectionStore: Sendable {
    let secrets: any SecretStore
    let preferences: SyncPreferences

    /// Every secret Connect owns: the key, its expiry and the access token cached from it.
    static let keys: [SecretKey] = [.garminAPIKey, .garminAPIKeyExpiry, .garminAccessToken, .garminAccessTokenExpiry]

    /// The connection now. A key the Keychain cannot read is removed and reported lost, so the user can paste it
    /// again; any other Keychain failure throws (the screen offers "Try again").
    func load() throws -> GarminConnection {
        let key: Secret?
        do {
            key = try secrets.secret(for: .garminAPIKey)
        } catch SecretStoreError.undecodable {
            for item in Self.keys {
                try secrets.removeSecret(for: item)
            }
            return GarminConnection(hasKey: false, keyExpiry: nil, keyRejected: false, keyLost: true)
        }
        let expiry = try? secrets.secret(for: .garminAPIKeyExpiry)
        return GarminConnection(
            hasKey: key != nil,
            keyExpiry: expiry?.reveal(),
            keyRejected: key != nil && preferences.garminKeyRejected,
            keyLost: key == nil && preferences.garminKeySaved)
    }

    /// Stores a key Garmin accepted, with its expiry day. A new key starts clean: the old key's rejection and the
    /// last sync failure belonged to the old key (Android AUD-032).
    func save(key: Secret, expiry: String) throws {
        try secrets.setSecret(key, for: .garminAPIKey)
        if let value = Secret(expiry) {
            try secrets.setSecret(value, for: .garminAPIKeyExpiry)
        } else {
            try secrets.removeSecret(for: .garminAPIKeyExpiry)
        }
        try secrets.removeSecret(for: .garminAccessToken)
        try secrets.removeSecret(for: .garminAccessTokenExpiry)
        preferences.garminKeySaved = true
        preferences.garminKeyRejected = false
        preferences.lastFailure = nil
    }

    /// Disconnects: removes the key, its expiry and the cached token, and clears the flags so no stale "reconnect"
    /// message lingers.
    func forget() throws {
        for item in Self.keys {
            try secrets.removeSecret(for: item)
        }
        preferences.garminKeySaved = false
        preferences.garminKeyRejected = false
        preferences.lastFailure = nil
    }
}

/// The Today banner's reminder (IOS-033): from 7 days before the key expires, and once it has expired.
struct GarminKeyReminder: Equatable, Sendable {
    /// How many days before expiry the banner appears.
    static let leadDays = 7

    /// The expiry day, `YYYY-MM-DD`.
    let expiry: String
    /// Days from today to the expiry; negative once it has passed.
    let daysLeft: Int

    /// The reminder for `connection` on `today`, or nil when there is nothing to remind.
    init?(connection: GarminConnection, today: String) {
        guard
            connection.hasKey, let expiry = connection.keyExpiry,
            let days = GarminKeyDates.days(from: today, to: expiry), days <= Self.leadDays
        else { return nil }
        self.expiry = expiry
        daysLeft = days
    }

    var isExpired: Bool { daysLeft < 0 }

    var title: String {
        if isExpired { return GarminConnectText.bannerExpiredTitle }
        if daysLeft == 0 { return GarminConnectText.bannerTodayTitle }
        return GarminConnectText.bannerSoonTitle(days: daysLeft)
    }

    var detail: String {
        isExpired
            ? GarminConnectText.bannerExpiredDetail(GarminKeyDates.display(expiry))
            : GarminConnectText.bannerSoonDetail(GarminKeyDates.display(expiry))
    }
}
