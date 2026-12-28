import SnapshotTesting
import SwiftUI
import UIKit

@testable import Stride

/// The devices the plan is drawn on.
enum PlanSnapshotDevice {
    case iPhone
    case iPad

    var config: ViewImageConfig {
        switch self {
        case .iPhone: .iPhone13Pro
        case .iPad: .iPadPro12_9(.portrait)
        }
    }

    var idiom: UIUserInterfaceIdiom {
        switch self {
        case .iPhone: .phone
        case .iPad: .pad
        }
    }

    var sizeClass: UserInterfaceSizeClass {
        switch self {
        case .iPhone: .compact
        case .iPad: .regular
        }
    }
}

/// What the plan's snapshot suites share.
@MainActor
protocol PlanSnapshotting {}

extension PlanSnapshotting {
    /// Every snapshot renders at 2x, whatever the simulator's own screen scale.
    static var displayScale: CGFloat { 2 }

    static func traits(
        _ device: PlanSnapshotDevice, style: UIUserInterfaceStyle, size: DynamicTypeSize
    ) -> UITraitCollection {
        UITraitCollection { traits in
            traits.userInterfaceStyle = style
            traits.preferredContentSizeCategory = UIContentSizeCategory(size)
            traits.displayScale = displayScale
            traits.horizontalSizeClass = UIUserInterfaceSizeClass(device.sizeClass)
        }
    }

    /// Each configuration is compared on its own simulator only: text renders slightly differently on the other.
    static func runsHere(_ device: PlanSnapshotDevice) -> Bool {
        device.idiom == UIDevice.current.userInterfaceIdiom
    }

    static func styled(
        _ view: some View, _ device: PlanSnapshotDevice, style: UIUserInterfaceStyle, size: DynamicTypeSize
    ) -> some View {
        view
            .environment(\.horizontalSizeClass, device.sizeClass)
            .environment(\.colorScheme, style == .dark ? .dark : .light)
            .environment(\.dynamicTypeSize, size)
            // The bars grow in: without this a picture shows them half way.
            .environment(\.reduceMotionOverride, true)
            // The agenda beside the page is drawn from its first day: a jump leaves its rows out of the picture.
            .environment(\.agendaOpensAtDay, false)
    }
}
