import StrideEngine
import SwiftUI

/// Accessibility identifiers shared with the tests.
enum RunDetailID {
    static let loading = "run.loading"
    static let error = "run.error"
    static let missing = "run.missing"
    static let route = "run.route"
    static let openMap = "run.openMap"
    static let result = "run.execution"
    static let steps = "run.execution.steps"
    static let session = "run.session"
    static let traces = "run.traces"
    static let splits = "run.splits"
    static let laps = "run.splits.table"
    static let fade = "run.fade"
    static let load = "run.load"
    static let askCoach = "run.askCoach"
    static let attribution = "run.attribution"
}

/// One activity in the app (IOS-130, Android `ActivityDetailScreen`): read off the main thread, and again after a sync,
/// a mark or a check-in. `embedded` is the detail beside the Runs list on regular width (IOS-060): the list keeps the
/// navigation title.
struct RunDetailScreen: View {
    let activityId: Int64
    var embedded = false
    @Environment(\.runsContext) private var context
    /// Beside the list a quick second tap must win over a slow first run.
    @State private var run = NewestLoad<RunDetailModel?>()

    var body: some View {
        RunDetailView(load: run.state, embedded: embedded, asksFeel: true) {
            Task { await reload() }
        }
        .task(id: activityId) { await reload() }
        .reloadsOnDataChange { await reload() }
    }

    private func reload() async {
        let context = context
        let activityId = activityId
        await run.load { try RunsLoader.detail(activityId: activityId, context: context) }
    }
}

/// The page of a loaded (or loading, missing or failed) activity. "Full-screen map" (MAP-022) covers the screen on
/// iPhone; on iPad it opens beside the page where there is room for both (`WideLayout`).
struct RunDetailView: View {
    let load: RunsLoad<RunDetailModel?>
    let embedded: Bool
    /// "How did it feel?" is on the page; it reads and stores its own answer.
    let asksFeel: Bool
    let onRetry: () -> Void
    @Environment(\.horizontalSizeClass) private var sizeClass
    @State private var mapOpen: Bool

    init(
        load: RunsLoad<RunDetailModel?>, embedded: Bool = false, asksFeel: Bool = false,
        mapOpen: Bool = false, onRetry: @escaping () -> Void = {}
    ) {
        self.load = load
        self.embedded = embedded
        self.asksFeel = asksFeel
        self.onRetry = onRetry
        _mapOpen = State(initialValue: mapOpen)
    }

    var body: some View {
        if embedded {
            screen
        } else {
            screen
                .navigationTitle(RunsText.title)
                .navigationBarTitleDisplayMode(.inline)
        }
    }

    private var screen: some View {
        content
            .background(FloodlitColors.background.color.ignoresSafeArea())
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(Route.activityDetail(activityId: 0).screenID)
    }

    @ViewBuilder private var content: some View {
        switch load {
        case .loading:
            FloodlitPage {
                SkeletonScreen(label: RunsText.loading, heroHeight: RunRouteHero.height)
                    .accessibilityIdentifier(RunDetailID.loading)
            }
        case .failed:
            FloodlitPage {
                ErrorState(
                    message: TodayText.loadErrorMessage, title: TodayText.loadErrorTitle,
                    retryLabel: TodayText.tryAgain, onRetry: onRetry
                )
                .accessibilityElement(children: .contain)
                .accessibilityIdentifier(RunDetailID.error)
            }
        case .loaded(.none):
            FloodlitPage {
                EmptyState(title: RunsText.notFoundTitle, message: RunsText.notFoundMessage)
                    .accessibilityElement(children: .contain)
                    .accessibilityIdentifier(RunDetailID.missing)
            }
        case .loaded(let model?):
            GeometryReader { geometry in
                loaded(model, sideBySide: WideLayout.splits(sizeClass, width: geometry.size.width))
            }
        }
    }

    /// The page with the open map beside it (`sideBySide`) or over it. The page is the same view with and without the map,
    /// so that the feel card's open sheet stays.
    private func loaded(_ model: RunDetailModel, sideBySide: Bool) -> some View {
        let besideMap = sideBySide && mapOpen && model.route != nil
        return HStack(spacing: 0) {
            ScrollView {
                RunDetailContent(
                    model: model, onOpenMap: { mapOpen = true }, showsRoute: !besideMap, asksFeel: asksFeel)
            }
            .frame(maxWidth: besideMap ? 440 : .infinity)
            if besideMap, let route = model.route {
                Divider()
                // A map of its own for each run: picking another in the Runs list starts on that run's route.
                RouteFullMap(route: route)
                    .id(model.id)
            }
        }
        .toolbar {
            if besideMap {
                ToolbarItem(placement: .primaryAction) {
                    Button(RunsText.closeMap) { mapOpen = false }
                        .accessibilityIdentifier(RouteFullMapID.close)
                }
            }
        }
        // A run without a route has no map: it stays closed for the next run that has one.
        .onChange(of: model.route == nil, initial: true) { _, isGone in
            if isGone { mapOpen = false }
        }
        .fullScreenCover(
            isPresented: Binding(get: { mapOpen && !sideBySide && model.route != nil }, set: { mapOpen = $0 })
        ) {
            if let route = model.route {
                RouteMapCover(title: model.page.name, route: route) { mapOpen = false }
            }
        }
    }
}

/// The full-screen map on iPhone: the run's name and "Done" over the map and its controls.
struct RouteMapCover: View {
    let title: String
    let route: RouteModel
    var onClose: () -> Void

    var body: some View {
        NavigationStack {
            RouteFullMap(route: route)
                .ignoresSafeArea(.container, edges: .horizontal)
                .background(FloodlitColors.background.color.ignoresSafeArea())
                .navigationTitle(title)
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .confirmationAction) {
                        Button(RunsText.done, action: onClose)
                            .accessibilityIdentifier(RouteFullMapID.close)
                    }
                }
        }
    }
}

/// The page itself, in the order a runner asks: did I hit it, how did it feel, what happened when, did I hold up.
struct RunDetailContent: View {
    let model: RunDetailModel
    var onOpenMap: () -> Void = {}
    /// False beside the open map on iPad, which already shows the route.
    var showsRoute = true
    var asksFeel = false
    /// The picked moment of every chart and both routes.
    @State private var scrubber: ChartScrubber

    init(
        model: RunDetailModel, onOpenMap: @escaping () -> Void = {}, showsRoute: Bool = true, asksFeel: Bool = false,
        picked: Int? = nil
    ) {
        self.model = model
        self.onOpenMap = onOpenMap
        self.showsRoute = showsRoute
        self.asksFeel = asksFeel
        _scrubber = State(initialValue: ChartScrubber(index: picked))
    }

    var body: some View {
        VStack(spacing: 0) {
            if showsRoute, let route = model.route {
                RunRouteHero(route: route, scrubber: scrubber, onOpenMap: onOpenMap)
            }
            VStack(alignment: .leading, spacing: FloodlitSpacing.large) {
                if model.route == nil {
                    RunPlainHero(model: model)
                } else {
                    RunHeading(model: model)
                }
                RunFigures(figures: model.page.figures)
                cards
            }
            .padding(FloodlitSpacing.screen)
            .frame(maxWidth: 720)
        }
        .frame(maxWidth: .infinity)
        // Another run's charts have other moments.
        .onChange(of: model.id) { scrubber.index = nil }
    }

    @ViewBuilder private var cards: some View {
        let page = model.page
        if let result = page.detail.execution {
            RunResultCard(result: result)
                .id(model.id)
        }
        if let session = page.detail.session {
            RunSessionLink(session: session)
        }
        if asksFeel {
            // An answer of its own for each run: picking another in the Runs list never shows the last one's.
            RunFeelCard(activityId: model.id)
                .id(model.id)
        }
        if !page.traces.isEmpty {
            RunTracesCard(page: page, route: model.route, scrubber: scrubber)
        }
        if !page.detail.splits.isEmpty || !page.laps.isEmpty {
            RunSplitsCard(page: page)
                .id(model.id)
        }
        if let fade = page.detail.fade {
            RunFadeCard(fade: fade)
        }
        if !page.zones.isEmpty {
            RunZonesCard(zones: page.zones)
        }
        if let load = page.load {
            RunLoadCard(load: load)
        }
        RowGroup {
            NavigationLink(value: Route.coach(activityId: model.id)) {
                LinkRowLabel(RunsText.askCoach, icon: .system("bubble.left.and.bubble.right"))
            }
            .buttonStyle(.floodlitPress)
            .accessibilityIdentifier(RunDetailID.askCoach)
        }
        UnitText(RunsText.attribution(source: page.source))
            .font(StrideFont.body(TypeScale.xSmall))
            .foregroundStyle(FloodlitColors.textMuted.color)
            .padding(.vertical, FloodlitSpacing.small)
            .accessibilityIdentifier(RunDetailID.attribution)
    }
}
