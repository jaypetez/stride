import StrideEngine
import SwiftUI

/// The Morning report card in You (IOS-105): the switch, the time while it is on, what it does (iOS decides the exact
/// time, as the sync card says), and, when notifications are off for Stride, why nothing will come and a way to
/// Settings. The words are ``YouText``'s; the notification's own text is the engine's.
struct YouMorningReportCard: View {
    let state: YouState
    var actions = YouActions.none
    var locale: Locale = .autoupdatingCurrent

    var body: some View {
        StrideCard {
            Toggle(isOn: isOn) {
                Text(YouText.morningReport)
                    .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                    .foregroundStyle(BrandColors.text.color)
            }
            .tint(BrandColors.accentText.color)
            .frame(minHeight: Spacing.step10)
            .accessibilityIdentifier(YouID.morningReport)
            if state.morningReportOn {
                DatePicker(selection: time, displayedComponents: .hourAndMinute) {
                    Text(YouText.morningReportTime)
                        .font(StrideFont.body(TypeScale.medium))
                        .foregroundStyle(BrandColors.text.color)
                }
                .tint(BrandColors.accentText.color)
                .frame(minHeight: Spacing.step10)
                .environment(\.locale, locale)
                .accessibilityIdentifier(YouID.morningReportTime)
            }
            Text(YouText.morningReportSubtitle)
                .font(StrideFont.body(TypeScale.small))
                .foregroundStyle(BrandColors.textMuted.color)
            if state.notificationsDenied {
                Text(YouText.notificationsDenied)
                    .font(StrideFont.body(TypeScale.small, weight: .semiBold))
                    .foregroundStyle(BrandColors.dangerText.color)
                Button(YouText.openSettings, action: actions.openNotificationSettings)
                    .buttonStyle(.strideOutlined)
                    .accessibilityIdentifier(YouID.notificationSettings)
            }
        }
    }

    private var isOn: Binding<Bool> {
        Binding(get: { state.morningReportOn }, set: { actions.setMorningReport($0) })
    }

    private var time: Binding<Date> {
        Binding(
            get: { YouMorningTime.date(state.morningReportMinute) },
            set: { actions.setMorningReportTime(YouMorningTime.minute(of: $0)) })
    }
}

/// The time picker's date for a time of day stored as minutes after midnight, and back: the clock face only, on a
/// fixed day in the phone's calendar, which the picker shows in the same zone.
enum YouMorningTime {
    /// 1 January 2026, 12:00 UTC: any day works; the picker shows only the time.
    private static let reference = Date(timeIntervalSince1970: 1_767_268_800)

    static func date(_ minute: Int, calendar: Calendar = .current) -> Date {
        calendar.date(bySettingHour: minute / 60, minute: minute % 60, second: 0, of: reference) ?? reference
    }

    static func minute(of date: Date, calendar: Calendar = .current) -> Int {
        let parts = calendar.dateComponents([.hour, .minute], from: date)
        return (parts.hour ?? 0) * 60 + (parts.minute ?? 0)
    }
}

#Preview {
    ScrollView {
        YouMorningReportCard(
            state: YouState(
                profile: RunnerProfile(), units: .metric, routeTrimMetres: 0, syncWindowDays: 180,
                garminConnected: true, garminKeyRejected: false, demoOn: false, coachOn: false, version: "0.3.0",
                morningReportOn: true, notificationsDenied: true)
        )
        .padding()
    }
}
