import Foundation
import Observation
import UserNotifications

/// A link a tapped notification opens (IOS-105), held until a window takes it: on a cold launch from the notification
/// the tap arrives before any window is on screen. Each window's ``AppRoot`` opens it through the app's deep links
/// (`DeepLink`), so the morning report's `stride://today` opens Today like any other link.
@MainActor
@Observable
final class NotificationLinks {
    static let shared = NotificationLinks()

    /// The link waiting to be opened.
    private(set) var pending: URL?

    func open(_ url: URL) {
        pending = url
    }

    /// The waiting link, once, for a window that is in front: on iPad a window in the background leaves it for the one
    /// the tap brings up.
    func take(isActive: Bool) -> URL? {
        guard isActive else { return nil }
        defer { pending = nil }
        return pending
    }
}

/// The notification centre's delegate, set at launch: a tap on the morning report opens its link, and a notification
/// that arrives while Stride is open still shows as a banner (the launch and foreground checks post while it is).
@MainActor
final class NotificationDelegate: NSObject, UNUserNotificationCenterDelegate {
    static let shared = NotificationDelegate()

    /// The link `userInfo` names, or Today's.
    nonisolated static func link(in userInfo: [AnyHashable: Any]) -> URL? {
        let link = userInfo[SystemMorningNotifier.linkKey] as? String ?? SystemMorningNotifier.link
        return URL(string: link)
    }

    nonisolated func userNotificationCenter(
        _ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse,
        withCompletionHandler completionHandler: @escaping () -> Void
    ) {
        if let url = Self.link(in: response.notification.request.content.userInfo) {
            Task { @MainActor in NotificationLinks.shared.open(url) }
        }
        completionHandler()
    }

    nonisolated func userNotificationCenter(
        _ center: UNUserNotificationCenter, willPresent notification: UNNotification,
        withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void
    ) {
        completionHandler([.banner, .list, .sound])
    }
}
