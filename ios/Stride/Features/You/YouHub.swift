import StrideEngine
import SwiftUI

/// You's first page (Android `YouScreen`): the runner, a Garmin key that needs them, the race they are running for,
/// then one row for each page. Shoes and strength get their rows with their pages.
struct YouHub: View {
    let data: YouPageData
    /// The page shown beside this one on iPad.
    var selected: Route?
    /// Shows a page beside this one; without it a row pushes its page.
    var select: ((Route) -> Void)?

    private var state: YouState { data.state }

    var body: some View {
        FloodlitPage {
            RowGroup {
                link(
                    .profileEdit, YouID.profile,
                    LinkRowLabel(
                        YouText.profileTitle(state.profile), subtitle: YouText.profileSummary(state.profile),
                        icon: .brand(.user)))
            }
            if let attention = state.attention {
                notice(attention)
            }
            if let race = state.goal {
                YouGoalHero(race: race, locale: data.locale)
            } else {
                RowGroup {
                    link(
                        .goal, YouID.goal,
                        LinkRowLabel(
                            YouText.goalNone, subtitle: YouText.goalNoneText, icon: .brand(.flagCheckered)))
                }
            }
            RowGroup {
                page(
                    .connections, YouID.connections, YouText.connections, connections, .system("link"),
                    status: connectionStatus)
                link(
                    .coach(activityId: nil), YouID.coach,
                    LinkRowLabel(
                        YouText.aiCoach, subtitle: state.coachOn ? YouText.coachOn : YouText.coachOff,
                        icon: .brand(.lightning)))
            }
            RowGroup {
                page(.appearance, YouID.appearance, YouText.appearance, appearance, .brand(.ruler))
                page(.notifications, YouID.notifications, YouText.notifications, notifications, .system("bell"))
            }
            RowGroup {
                page(.dataPrivacy, YouID.data, YouText.data, YouText.dataText, .system("lock"))
                link(
                    .methods(anchor: nil), YouID.methods,
                    LinkRowLabel(
                        YouText.methods, subtitle: YouText.methodsSubtitle, icon: .brand(.chartLineUp)))
                page(.about, YouID.about, YouText.about, nil, .system("info.circle"))
            }
        }
        // On the page's content too: a scroll view's own identifier does not reach the UI tests.
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(YouID.content)
    }

    // MARK: Rows

    private func link(_ route: Route, _ id: String, _ label: LinkRowLabel) -> some View {
        NavigationLink(value: route) { label }
            .buttonStyle(.floodlitPress)
            .accessibilityIdentifier(id)
    }

    /// A row whose page can also show beside this one.
    @ViewBuilder private func page(
        _ route: Route, _ id: String, _ title: String, _ subtitle: String?, _ icon: StrideGlyph,
        status: StatusPill? = nil
    ) -> some View {
        if let select {
            LinkRow(title, subtitle: subtitle, icon: icon, status: status) { select(route) }
                .overlay(alignment: .leading) {
                    // The page that is open, also said to VoiceOver.
                    if route == selected {
                        Rectangle()
                            .fill(FloodlitColors.action.color)
                            .frame(width: FloodlitSpacing.xSmall)
                            .accessibilityHidden(true)
                    }
                }
                .accessibilityAddTraits(route == selected ? .isSelected : [])
                .accessibilityIdentifier(id)
        } else {
            link(route, id, LinkRowLabel(title, subtitle: subtitle, icon: icon, status: status))
        }
    }

    private func notice(_ attention: YouAttention) -> some View {
        NoticeCard(
            title: YouText.attentionTitle(attention), text: YouText.attentionText(attention),
            icon: .system("exclamationmark.triangle"), tone: attention.tone
        ) {
            NavigationLink(value: Route.connectGarmin) { Text(YouText.addKey) }
                .buttonStyle(.floodlit(.text))
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(YouID.attention)
    }

    // MARK: What each page says now

    private var connections: String {
        if state.demoOn { return YouText.connectionsDemo }
        guard state.hasSource else { return YouText.connectionsNone }
        if let last = data.sync?.lastSync {
            return YouText.lastSync(last, locale: data.locale, zone: data.zone)
        }
        return state.garminConnected ? YouText.connectionsFirst : YouText.appleHealth
    }

    private var connectionStatus: StatusPill? {
        guard !state.demoOn, state.hasSource || state.attention != nil else { return nil }
        return state.attention?.pill ?? StatusPill(text: YouText.statusOn, tone: .positive)
    }

    private var appearance: String {
        "\(YouText.unitsLabel(state.units)) · \(YouText.themeLabel(state.theme))"
    }

    private var notifications: String {
        state.morningReportOn
            ? YouText.morningOn(state.morningReportMinute, locale: data.locale) : YouText.morningOff
    }
}

/// The race the runner trains for and the days to it (Android `GoalCard`). While a check-in rules the race out, or has
/// stopped training, a calm card names the race and its date and counts nothing; it does not say why.
struct YouGoalHero: View {
    let race: GoalRace
    let locale: Locale

    var body: some View {
        StrideHero(
            tone: race.daysToGo == nil ? .calm : .go, tag: YouText.goal, title: YouText.raceTitle(race),
            supporting: YouText.raceDetail(race, locale: locale),
            number: race.daysToGo.map { HeroNumber(value: String($0), unit: YouText.daysToGo($0), size: .display) }
        ) {
            EmptyView()
        } actions: {
            NavigationLink(value: Route.race) { Text(YouText.goalOpen) }
                .buttonStyle(.floodlit(.hero))
                .accessibilityIdentifier(YouID.goalOpen)
            NavigationLink(value: Route.goal) { Text(YouText.goalChange) }
                .buttonStyle(.floodlit(.heroQuiet))
                .accessibilityIdentifier(YouID.goalChange)
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(YouID.goal)
    }
}

extension YouAttention {
    /// A key that still works is a lesser worry than one that does not.
    var tone: StrideTone { self == .keyExpiring ? .caution : .critical }

    @MainActor var pill: StatusPill {
        StatusPill(text: self == .keyExpiring ? YouText.statusExpiring : YouText.statusAttention, tone: tone)
    }
}

#Preview {
    NavigationStack {
        YouHub(
            data: YouPageData(
                state: YouState(
                    profile: RunnerProfile(), units: .metric, routeTrimMetres: 0, syncWindowDays: 180,
                    garminConnected: true, demoOn: false, coachOn: false, version: "0.3.0", attention: .keyExpiring,
                    goal: GoalRace(raceDate: "2027-03-14", daysToGo: 94, distance: "half"))))
    }
}
