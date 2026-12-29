import SwiftUI

/// You → Data and privacy (Android `DataPrivacyScreen`): what is stored, what route maps give away, what the coach may
/// send, a copy to keep, and at the very end the way to delete it all. It says that pain and illness answers exist only
/// here (ADR 0011), never whether there is one.
struct YouDataPrivacy: View {
    let data: YouPageData

    var body: some View {
        SectionHeader(YouText.stored)
        RowGroup {
            stored(.personSimpleRun, YouText.storedRuns, YouText.storedRunsText)
            stored(.heartbeat, YouText.storedHealth, YouText.storedHealthText)
            stored(.calendar, YouText.storedPlan, YouText.storedPlanText)
            stored(.user, YouText.title, YouText.storedYouText)
        }
        SectionHeader(YouText.routeMaps)
        RowGroup {
            GroupItem {
                YouHeading(text: RouteTrimSetting.title)
                YouHint(text: YouText.routeTrimSubtitle)
                ChoiceChips(
                    RouteTrimSetting.choices.map {
                        SwitchSegment(value: $0.metres, label: $0.label, id: YouID.routeTrim($0.metres))
                    }, selected: data.state.routeTrimMetres, groupLabel: RouteTrimSetting.title,
                    onTap: data.actions.setRouteTrim)
            }
        }
        SectionHeader(YouText.aiCoach)
        RowGroup {
            GroupItem {
                YouCoachConsent()
                if data.state.coachOn && data.state.demoOn {
                    YouHint(text: YouText.coachDemo)
                } else if data.state.coachOn {
                    StrideButton(YouText.turnOffCoach, kind: .tonal, action: data.actions.turnOffCoach)
                        .accessibilityIdentifier(YouID.turnOffCoach)
                }
            }
        }
        SectionHeader(YouText.yourData)
        YouMessage(text: data.message)
        RowGroup {
            LinkRow(
                YouText.export, subtitle: YouText.exportSubtitle, icon: .system("square.and.arrow.up"),
                action: data.actions.export
            )
            .disabled(data.busy)
            .accessibilityIdentifier(YouID.export)
        }
        RowGroup {
            if data.state.demoOn {
                // The runner's own data is behind the demo: the way out stands where "Delete all data" is otherwise.
                GroupItem {
                    YouBody(text: YouText.deleteDemo)
                    StrideButton(YouText.exitDemo, kind: .tonal, action: data.actions.exitDemo)
                        .disabled(data.busy)
                        .accessibilityIdentifier(YouID.dataExitDemo)
                }
            } else {
                LinkRow(
                    YouText.delete, subtitle: YouText.deleteSubtitle, icon: .system("trash"), isCritical: true,
                    action: data.actions.delete
                )
                .disabled(data.busy)
                .accessibilityIdentifier(YouID.delete)
            }
        }
        YouHint(text: YouText.deleteCalendar)
    }

    private func stored(_ icon: StrideIcon, _ title: String, _ text: String) -> some View {
        GroupItem {
            SideBySide(spacing: FloodlitSpacing.large) {
                GlyphImage(.brand(icon))
                    .foregroundStyle(FloodlitColors.textMuted.color)
                VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
                    YouHeading(text: title)
                    YouHint(text: text)
                }
            }
            .accessibilityElement(children: .combine)
        }
    }
}

/// Whether the runner allowed Stride to send the coach's facts to Anthropic (App Review 5.1.2(i)), and "Withdraw
/// permission". Withdrawing here also stops the coach screen (``CoachScreen``).
struct YouCoachConsent: View {
    @AppStorage(CoachPreferences.Key.consentVersion) private var version = 0

    private var consent: Bool { version >= CoachPreferences.consentVersion }

    var body: some View {
        YouBody(text: consent ? YouText.coachAllowed : YouText.coachNotAllowed)
            .accessibilityIdentifier(YouID.coachConsent)
        if consent {
            StrideButton(YouText.coachWithdraw, kind: .tonal) { version = 0 }
                .accessibilityIdentifier(YouID.coachWithdraw)
        }
    }
}
