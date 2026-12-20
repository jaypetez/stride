import SwiftUI

/// iPad's regular-width layouts (IOS-060): the widths, in points, at which Runs, Plan and Fitness leave the iPhone
/// layout. These are layout choices, not training numbers. Compact width (iPhone, Slide Over, a narrow Stage Manager
/// or Split View window) always keeps the iPhone layout, and so does a regular window too narrow for two panes.
enum WideLayout {
    /// The list (Runs) or agenda (Plan) column beside the detail.
    static let listWidth: CGFloat = 320
    /// The narrowest content that splits into a list and a detail: the list plus a detail as wide as the list.
    static let splitMinWidth: CGFloat = 640
    /// The narrowest content that lays the Fitness cards out in two columns.
    static let twoColumnMinWidth: CGFloat = 640
    /// The narrowest content that lays the Fitness cards out in three columns.
    static let threeColumnMinWidth: CGFloat = 1_000
    /// The widest a wide layout's content grows; past it, it is centred.
    static let maxContentWidth: CGFloat = 1_400

    /// True when content this wide, in this size class, shows a list and a detail side by side.
    static func splits(_ sizeClass: UserInterfaceSizeClass?, width: CGFloat) -> Bool {
        sizeClass == .regular && width >= splitMinWidth
    }

    /// The number of card columns: one on compact width, else two or three as the width allows.
    static func columns(_ sizeClass: UserInterfaceSizeClass?, width: CGFloat) -> Int {
        guard sizeClass == .regular else { return 1 }
        if width >= threeColumnMinWidth {
            return 3
        }
        return width >= twoColumnMinWidth ? 2 : 1
    }
}
