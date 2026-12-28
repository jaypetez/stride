/// The pages a screen offers once they are built: nil until ``Route/hasScreen`` says so, so a screen cannot link to a
/// page the app has not got yet. A screen takes such a page from here and never names its route; `RouteParityTests`
/// fails when one does.
enum BuiltPage {
    static func session(date: String, index: Int) -> Route? { built(.session(date: date, index: index)) }

    static var planEdit: Route? { built(.planEdit) }

    static var raceDay: Route? { built(.raceDay) }

    static var racePacing: Route? { built(.racePacing) }

    static var fuel: Route? { built(.fuel) }

    static var readiness: Route? { built(.readiness) }

    static var week: Route? { built(.week()) }

    private static func built(_ route: Route) -> Route? { route.hasScreen ? route : nil }
}
