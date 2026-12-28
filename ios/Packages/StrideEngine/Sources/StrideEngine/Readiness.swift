internal import StrideEngineKt

// The texts of the readiness page (IOS-123) that do not change with the day. The day's own are in ``ReadinessScreenModel``.

extension ReadinessScreenModel {
    /// How readiness is worked out, and what it does not do.
    public static var howItWorks: String { ReadinessBridge.shared.howItWorks() }

    /// What readiness is not.
    public static var disclaimer: String { ReadinessBridge.shared.disclaimer() }
}
