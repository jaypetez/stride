import SwiftUI

/// You → Connections (Android `ConnectionsScreen`): where runs and health data come from, how far back to sync, and the
/// demo.
struct YouConnections: View {
    let data: YouPageData

    private var state: YouState { data.state }

    var body: some View {
        RowGroup {
            NavigationLink(value: Route.connectGarmin) {
                LinkRowLabel(YouText.garmin, subtitle: garminText, icon: .brand(.watch), status: garminStatus)
            }
            .buttonStyle(.floodlitPress)
            .accessibilityIdentifier(YouID.garmin)
            NavigationLink(value: Route.connectHealth) {
                LinkRowLabel(
                    YouText.appleHealth, subtitle: YouText.healthText, icon: .brand(.heartbeat),
                    status: Self.onOff(state.healthOn))
            }
            .buttonStyle(.floodlitPress)
            .accessibilityIdentifier(YouID.health)
        }
        SectionHeader(YouText.sync)
        RowGroup {
            GroupItem {
                YouHeading(text: YouText.syncHistory)
                ChoiceChips(
                    YouSyncWindow.choices.map {
                        SwitchSegment(value: $0, label: YouText.syncWindow($0), id: YouID.syncWindow($0))
                    }, selected: state.syncWindowDays, groupLabel: YouText.syncHistory,
                    onTap: data.actions.setSyncWindow)
            }
            GroupItem {
                syncStatus
                StrideButton(
                    YouText.syncNow, icon: .system("arrow.triangle.2.circlepath"), kind: .tonal,
                    action: data.actions.syncNow
                )
                .disabled(!state.canSyncNow || data.busy || data.sync?.progress.isRunning == true)
                .accessibilityIdentifier(YouID.sync)
            }
        }
        SectionHeader(YouText.demoMode)
        RowGroup {
            GroupItem {
                YouBody(text: state.demoOn ? YouText.demoOn : YouText.demoOff)
                StrideButton(
                    state.demoOn ? YouText.exitDemo : YouText.tryDemo, icon: .system("flask"), kind: .tonal,
                    action: state.demoOn ? data.actions.exitDemo : data.actions.enterDemo
                )
                .disabled(data.busy)
                .accessibilityIdentifier(YouID.demo)
            }
        }
        YouMessage(text: data.message)
    }

    static func onOff(_ isOn: Bool) -> StatusPill {
        StatusPill(text: isOn ? YouText.statusOn : YouText.statusOff, tone: isOn ? .positive : .neutral)
    }

    private var garminText: String {
        if let attention = state.attention { return YouText.attentionTitle(attention) }
        guard state.garminConnected, let last = data.sync?.lastSync else { return YouText.garminText }
        return YouText.lastSync(last, locale: data.locale, zone: data.zone)
    }

    private var garminStatus: StatusPill { state.attention?.pill ?? Self.onOff(state.garminConnected) }

    /// Why nothing syncs, or how the last sync went. Garmin's progress only: an Apple Health read ends in the message.
    @ViewBuilder private var syncStatus: some View {
        if state.demoOn {
            YouBody(text: YouText.syncDemo)
        } else if !state.hasSource {
            YouBody(text: YouText.syncNoSource)
        } else {
            if state.garminConnected, let sync = data.sync {
                let status = SyncStatusText(progress: sync.progress, lastSync: sync.lastSync)
                YouHeading(text: status.title)
                YouBody(text: status.detail)
                if let last = sync.lastSync {
                    YouHint(text: YouText.lastSync(last, locale: data.locale, zone: data.zone))
                }
            }
            YouHint(text: SyncStatusText.backgroundNote)
        }
    }
}

/// You → Connections → Apple Health (IOS-090): a second source, off by default, and what it reads.
struct YouAppleHealth: View {
    let data: YouPageData

    private var state: YouState { data.state }

    var body: some View {
        RowGroup {
            SwitchRow(
                YouText.appleHealth, subtitle: status,
                isOn: Binding(get: { state.healthOn }, set: { data.actions.setHealth($0) })
            )
            // Not disabled in demo mode or without HealthKit: a tap says why it stays off (a dimmed switch would
            // fail the contrast audit and explain nothing).
            .disabled(data.busy)
            .accessibilityIdentifier(YouID.healthSwitch)
        }
        YouMessage(text: data.message)
    }

    private var status: String {
        if !state.healthAvailable { return YouText.healthUnavailable }
        if state.demoOn { return YouText.healthDemo }
        return state.healthOn ? YouText.healthOnSubtitle : YouText.healthOffSubtitle
    }
}
