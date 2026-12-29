import SwiftUI

/// You → Notifications (Android `NotificationsScreen`): the morning report (IOS-105), its time while it is on, and the
/// way to the system's own page. When notifications are off for Stride it says why nothing will come.
struct YouNotifications: View {
    let data: YouPageData

    private var state: YouState { data.state }

    var body: some View {
        if state.notificationsDenied {
            NoticeCard(
                title: YouText.notificationsDeniedTitle, text: YouText.notificationsDenied,
                icon: .system("bell.slash")
            ) {
                StrideButton(YouText.openSettings, kind: .text, action: data.actions.openNotificationSettings)
            }
        }
        RowGroup {
            SwitchRow(
                YouText.morningReport, subtitle: YouText.morningReportSubtitle,
                isOn: Binding(get: { state.morningReportOn }, set: { data.actions.setMorningReport($0) })
            )
            .accessibilityIdentifier(YouID.morningReport)
            if state.morningReportOn {
                GroupItem { timePicker }
            }
        }
        YouHint(text: YouText.morningReportHint)
        RowGroup {
            LinkRow(
                YouText.notificationSettings, subtitle: YouText.notificationSettingsText, icon: .system("bell"),
                action: data.actions.openNotificationSettings
            )
            .accessibilityIdentifier(YouID.notificationSettings)
        }
    }

    private var timePicker: some View {
        DateRow {
            DatePicker(YouText.morningReportTime, selection: time, displayedComponents: .hourAndMinute)
                .tint(FloodlitColors.action.color)
                .environment(\.locale, data.locale)
                .accessibilityIdentifier(YouID.morningReportTime)
        } label: {
            YouHeading(text: YouText.morningReportTime)
        }
    }

    private var time: Binding<Date> {
        Binding(
            get: { YouMorningTime.date(state.morningReportMinute) },
            set: { data.actions.setMorningReportTime(YouMorningTime.minute(of: $0)) })
    }
}
