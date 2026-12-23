import StrideEngine
import SwiftUI

/// The You screen for a loaded state, scrolling.
struct YouContent: View {
    let state: YouState
    var actions = YouActions.none
    var busy = false
    var message: String?
    var sync: YouSyncInfo?

    var body: some View {
        ScrollView {
            YouCards(state: state, actions: actions, busy: busy, message: message, sync: sync)
                .padding(Spacing.step5)
                // On the cards, as Races does: a scroll view's own identifier does not reach the UI tests.
                .accessibilityElement(children: .contain)
                .accessibilityIdentifier(YouID.content)
        }
        .background(BrandColors.background.color.ignoresSafeArea())
    }
}

/// Every card of the screen, top to bottom: what snapshots render. Each card mirrors one of Android's.
struct YouCards: View {
    let state: YouState
    var actions = YouActions.none
    var busy = false
    var message: String?
    var sync: YouSyncInfo?
    var locale: Locale = .autoupdatingCurrent

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step5) {
            if let message {
                Text(message)
                    .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                    .foregroundStyle(BrandColors.text.color)
                    .accessibilityIdentifier(YouID.message)
            }
            profileCard
            YouSectionHeader(title: YouText.display)
            displayCard
            YouSectionHeader(title: YouText.garminAndSync)
            garminCard
            healthCard
            syncCard
            if let sync {
                SyncStatusBanner(
                    progress: sync.progress, lastSync: sync.lastSync,
                    syncNow: state.canSyncNow ? sync.syncNow : nil)
            }
            YouMorningReportCard(state: state, actions: actions, locale: locale)
            YouSectionHeader(title: YouText.demoMode)
            demoCard
            YouSectionHeader(title: YouText.aiCoach)
            coachCard
            YouSectionHeader(title: YouText.yourData)
            dataCard
            YouSectionHeader(title: YouText.about)
            aboutCard
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private var profileCard: some View {
        NavigationLink(value: Route.profileEdit) {
            StrideCard {
                HStack(spacing: Spacing.step4) {
                    StrideIcon.user.image
                        .resizable()
                        .scaledToFit()
                        .frame(width: Spacing.step8, height: Spacing.step8)
                        .foregroundStyle(BrandColors.accentText.color)
                        .accessibilityHidden(true)
                    VStack(alignment: .leading, spacing: Spacing.step1) {
                        Text(YouText.profileTitle(state.profile))
                            .font(StrideFont.body(TypeScale.large, weight: .semiBold))
                            .foregroundStyle(BrandColors.text.color)
                        Text(YouText.profileSummary(state.profile, units: state.units, locale: locale))
                            .font(StrideFont.body(TypeScale.small))
                            .foregroundStyle(BrandColors.textMuted.color)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    Image(systemName: "chevron.right")
                        .foregroundStyle(BrandColors.textMuted.color)
                        .accessibilityHidden(true)
                }
            }
        }
        .buttonStyle(.plain)
        .accessibilityHint(YouText.editProfile)
        .accessibilityIdentifier(YouID.profile)
    }

    private var displayCard: some View {
        StrideCard {
            YouChoiceChips(
                title: YouText.units, choices: [Units.metric, .imperial], selected: state.units,
                label: YouText.unitsLabel, identifier: YouID.units, onSelect: actions.setUnits)
            YouChoiceChips(
                title: RouteTrimSetting.title, choices: RouteTrimSetting.choices.map(\.metres),
                selected: state.routeTrimMetres, label: routeTrimLabel, identifier: YouID.routeTrim,
                onSelect: actions.setRouteTrim)
            Text(YouText.routeTrimSubtitle)
                .font(StrideFont.body(TypeScale.small))
                .foregroundStyle(BrandColors.textMuted.color)
        }
    }

    private func routeTrimLabel(_ metres: Int) -> String {
        RouteTrimSetting.choices.first { $0.metres == metres }?.label ?? ""
    }

    private var garminCard: some View {
        NavigationLink(value: Route.connectGarmin) {
            StrideCard {
                HStack(spacing: Spacing.step4) {
                    YouActionRow(systemImage: "applewatch", title: YouText.garminConnect, subtitle: garminStatus)
                    YouStatusPill(
                        text: state.garminConnected && !state.garminKeyRejected ? YouText.statusOn : YouText.statusOff,
                        isProblem: state.garminKeyRejected)
                }
            }
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier(YouID.garmin)
    }

    private var garminStatus: String {
        if state.garminKeyRejected { return YouText.garminRejected }
        return state.garminConnected ? YouText.garminConnected : YouText.garminNotConnected
    }

    /// Apple Health as a second source (IOS-090): a switch, off by default, and what it reads.
    private var healthCard: some View {
        StrideCard {
            Toggle(isOn: Binding(get: { state.healthOn }, set: { actions.setHealth($0) })) {
                VStack(alignment: .leading, spacing: Spacing.step1) {
                    Text(YouText.appleHealth)
                        .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                        .foregroundStyle(BrandColors.text.color)
                    Text(healthStatus)
                        .font(StrideFont.body(TypeScale.small))
                        .foregroundStyle(BrandColors.textMuted.color)
                }
            }
            .tint(BrandColors.accentText.color)
            .frame(minHeight: Spacing.step10)
            // Not disabled in demo mode or without HealthKit: a tap says why it stays off (a dimmed switch would
            // fail the contrast audit and explain nothing).
            .disabled(busy)
            .accessibilityIdentifier(YouID.appleHealth)
        }
    }

    private var healthStatus: String {
        if !state.healthAvailable { return YouText.healthUnavailable }
        if state.demoOn { return YouText.healthDemo }
        return state.healthOn ? YouText.healthOnSubtitle : YouText.healthOffSubtitle
    }

    private var syncCard: some View {
        StrideCard {
            YouChoiceChips(
                title: YouText.syncHistory, choices: YouSyncWindow.choices, selected: state.syncWindowDays,
                label: YouText.syncWindow, identifier: YouID.syncWindow, onSelect: actions.setSyncWindow)
        }
    }

    private var demoCard: some View {
        StrideCard(subtitle: state.demoOn ? YouText.demoOn : YouText.demoOff) {
            if state.demoOn {
                Button(YouText.exitDemo, action: actions.exitDemo)
                    .buttonStyle(.strideOutlined)
                    .disabled(busy)
                    .accessibilityIdentifier(YouID.exitDemo)
            } else {
                Button(YouText.tryDemo, action: actions.enterDemo)
                    .buttonStyle(.strideOutlined)
                    .disabled(busy)
                    .accessibilityIdentifier(YouID.tryDemo)
            }
        }
    }

    private var coachCard: some View {
        StrideCard(subtitle: state.coachOn ? YouText.coachOn : YouText.coachOff) {
            NavigationLink(value: Route.coach(activityId: nil)) {
                Text(YouText.askCoach)
            }
            .buttonStyle(.stridePrimary)
            .accessibilityIdentifier(YouID.askCoach)
            YouCoachConsent()
            if state.coachOn {
                Button(YouText.turnOffCoach, action: actions.turnOffCoach)
                    .buttonStyle(.strideOutlined)
                    .accessibilityIdentifier(YouID.turnOffCoach)
            }
        }
    }

    private var dataCard: some View {
        StrideCard {
            Button(action: actions.export) {
                YouActionRow(
                    systemImage: "square.and.arrow.up", title: YouText.export, subtitle: YouText.exportSubtitle)
            }
            .buttonStyle(.plain)
            .disabled(busy)
            .accessibilityIdentifier(YouID.export)
            Button(action: actions.delete) {
                YouActionRow(
                    systemImage: "trash", title: YouText.delete, subtitle: YouText.deleteSubtitle,
                    tint: BrandColors.dangerText.color)
            }
            .buttonStyle(.plain)
            .disabled(busy)
            .accessibilityIdentifier(YouID.delete)
        }
    }

    private var aboutCard: some View {
        StrideCard {
            Text(YouText.version(state.version))
                .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                .foregroundStyle(BrandColors.text.color)
            Text(YouText.privacyNote)
                .font(StrideFont.body(TypeScale.medium))
                .foregroundStyle(BrandColors.text.color)
            Text(StrideEngine.shared.healthDisclaimer)
                .font(StrideFont.body(TypeScale.small))
                .foregroundStyle(BrandColors.textMuted.color)
            Text(YouText.garminAttribution)
                .font(StrideFont.body(TypeScale.small))
                .foregroundStyle(BrandColors.textMuted.color)
            NavigationLink(value: Route.methods(anchor: nil)) {
                YouActionRow(systemImage: nil, title: YouText.methods, subtitle: YouText.methodsSubtitle)
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier(YouID.methods)
            NavigationLink(value: Route.licences) {
                YouActionRow(systemImage: nil, title: YouText.licences, subtitle: nil)
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier(YouID.licences)
        }
    }
}

#Preview {
    NavigationStack {
        YouContent(
            state: YouState(
                profile: RunnerProfile(), units: .metric, routeTrimMetres: 0, syncWindowDays: 180,
                garminConnected: false, garminKeyRejected: false, demoOn: true, coachOn: false, version: "0.3.0"))
    }
}
