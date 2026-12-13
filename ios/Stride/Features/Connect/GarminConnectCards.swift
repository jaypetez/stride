import SwiftUI

/// A problem that needs the user: a rejected or lost key.
struct GarminProblemCard: View {
    let title: String
    let text: String
    let identifier: String

    var body: some View {
        StrideCard {
            VStack(alignment: .leading, spacing: Spacing.step3) {
                HStack(alignment: .firstTextBaseline, spacing: Spacing.step3) {
                    Image(systemName: "exclamationmark.triangle")
                        .foregroundStyle(BrandColors.dangerText.color)
                        .accessibilityHidden(true)
                    Text(title)
                        .font(StrideFont.body(TypeScale.large, weight: .semiBold))
                        .foregroundStyle(BrandColors.text.color)
                        .accessibilityAddTraits(.isHeader)
                }
                Text(text)
                    .font(StrideFont.body(TypeScale.medium))
                    .foregroundStyle(BrandColors.text.color)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(identifier)
    }
}

/// An error message in the danger colour.
struct GarminErrorText: View {
    let message: String

    var body: some View {
        Text(message)
            .font(StrideFont.body(TypeScale.small))
            .foregroundStyle(BrandColors.dangerText.color)
            .accessibilityIdentifier(GarminConnectID.error)
    }
}

/// The connected key: its status in words, when it expires, and Disconnect (plus Done when nothing needs doing).
struct GarminConnectedCard: View {
    let model: GarminConnectModel
    let done: () -> Void

    private var warns: Bool { model.status != .connected }

    var body: some View {
        StrideCard(title: GarminConnectText.garminConnect) {
            Text(model.status.label)
                .font(StrideFont.body(TypeScale.small, weight: .semiBold))
                .foregroundStyle(warns ? BrandColors.dangerText.color : BrandColors.accentText.color)
                .padding(.horizontal, Spacing.step3)
                .padding(.vertical, Spacing.step1)
                .overlay {
                    Capsule().strokeBorder(
                        warns ? BrandColors.dangerText.color : BrandColors.accentText.color, lineWidth: 1)
                }
                .accessibilityIdentifier(GarminConnectID.status)
            Text(model.expiryText)
                .font(StrideFont.body(TypeScale.medium))
                .foregroundStyle(BrandColors.text.color)
            if model.isExpiringSoon {
                Text(GarminConnectText.expiringHint)
                    .font(StrideFont.body(TypeScale.medium))
                    .foregroundStyle(BrandColors.dangerText.color)
            }
            VStack(alignment: .leading, spacing: Spacing.step3) {
                Button(GarminConnectText.disconnect) { model.showDisconnect = true }
                    .buttonStyle(.strideOutlined)
                    .disabled(model.disconnecting)
                    .accessibilityIdentifier(GarminConnectID.disconnect)
                if !model.needsNewKey {
                    Button(GarminConnectText.done, action: done)
                        .buttonStyle(.stridePrimary)
                        .accessibilityIdentifier(GarminConnectID.done)
                }
            }
        }
    }
}

/// How to get a Personal API key, with a link to Garmin Connect's key page.
struct GarminSetupSteps: View {
    var body: some View {
        StrideCard(title: GarminConnectText.stepsTitle) {
            ForEach(Array(GarminConnectText.steps.enumerated()), id: \.offset) { index, step in
                HStack(alignment: .firstTextBaseline, spacing: Spacing.step4) {
                    Text(verbatim: "\(index + 1).")
                        .font(StrideFont.body(TypeScale.medium, weight: .bold))
                        .foregroundStyle(BrandColors.text.color)
                    Text(step)
                        .font(StrideFont.body(TypeScale.medium))
                        .foregroundStyle(BrandColors.text.color)
                }
                .accessibilityElement(children: .combine)
            }
            if let url = GarminConnectLinks.keyPage {
                Link(destination: url) {
                    Label(GarminConnectText.openGarmin, systemImage: "arrow.up.right.square")
                        .frame(maxWidth: .infinity)
                }
                .buttonStyle(.strideOutlined)
                .accessibilityIdentifier(GarminConnectID.openGarmin)
            }
        }
    }
}

/// The key form: the key (hidden unless shown), the lifetime chosen in Garmin Connect, the expiry day it gives (the
/// exact day can be changed), and Connect.
struct GarminKeyForm: View {
    let model: GarminConnectModel
    @State private var pickingExpiry = false

    private var key: Binding<String> {
        Binding(get: { model.keyInput }, set: { model.setKey($0) })
    }

    var body: some View {
        StrideCard(title: model.isConnected ? GarminConnectText.pasteNewKey : GarminConnectText.pasteKey) {
            VStack(alignment: .leading, spacing: Spacing.step2) {
                Text(GarminConnectText.keyLabel)
                    .font(StrideFont.body(TypeScale.small, weight: .semiBold))
                    .foregroundStyle(BrandColors.text.color)
                    .accessibilityHidden(true)
                HStack(spacing: Spacing.step2) {
                    keyField
                    Button {
                        model.keyVisible.toggle()
                    } label: {
                        Image(systemName: model.keyVisible ? "eye.slash" : "eye")
                            .frame(minWidth: Spacing.step10, minHeight: Spacing.step10)
                            .contentShape(Rectangle())
                    }
                    .foregroundStyle(BrandColors.accentText.color)
                    .accessibilityLabel(model.keyVisible ? GarminConnectText.hideKey : GarminConnectText.showKey)
                    .accessibilityIdentifier(GarminConnectID.showKey)
                }
                .padding(.leading, Spacing.step4)
                .overlay {
                    RoundedRectangle(cornerRadius: Radius.medium)
                        .strokeBorder(
                            model.error == nil ? BrandColors.border.color : BrandColors.dangerText.color, lineWidth: 1)
                }
                if let error = model.error {
                    GarminErrorText(message: error.message)
                }
            }
            GarminLifetimeChoice(model: model)
            VStack(alignment: .leading, spacing: Spacing.step1) {
                Text(GarminConnectText.expires(GarminKeyDates.display(model.expiry)))
                    .font(StrideFont.body(TypeScale.medium))
                    .foregroundStyle(BrandColors.text.color)
                    .accessibilityIdentifier(GarminConnectID.expiry)
                Button(GarminConnectText.change) { pickingExpiry = true }
                    .buttonStyle(.strideText)
                    .accessibilityLabel(GarminConnectText.changeExpiry)
            }
            Button {
                Task { await model.connect() }
            } label: {
                HStack(spacing: Spacing.step3) {
                    if model.connecting {
                        ProgressView()
                            .tint(BrandColors.onAccent.color)
                            .accessibilityLabel(GarminConnectText.connecting)
                    }
                    Text(GarminConnectText.connect)
                }
                .frame(maxWidth: .infinity)
            }
            .buttonStyle(.stridePrimary)
            .disabled(model.connecting)
            .accessibilityIdentifier(GarminConnectID.connect)
        }
        .sheet(isPresented: $pickingExpiry) {
            GarminExpiryPicker(model: model)
        }
    }

    @ViewBuilder private var keyField: some View {
        let prompt: Text = Text(GarminConnectText.keyLabel).foregroundStyle(BrandColors.textMuted.color)
        Group {
            if model.keyVisible {
                TextField(text: key, prompt: prompt) { Text(GarminConnectText.keyLabel) }
            } else {
                SecureField(text: key, prompt: prompt) { Text(GarminConnectText.keyLabel) }
            }
        }
        .font(StrideFont.body(TypeScale.medium))
        .foregroundStyle(BrandColors.text.color)
        .textInputAutocapitalization(.never)
        .autocorrectionDisabled()
        .privacySensitive()
        .frame(minHeight: Spacing.step10)
        .accessibilityIdentifier(GarminConnectID.keyField)
    }
}

/// The key lifetimes as a single choice: one full-width row each, so every one stays readable at any text size.
struct GarminLifetimeChoice: View {
    let model: GarminConnectModel

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step1) {
            Text(GarminConnectText.lifetimeTitle)
                .font(StrideFont.body(TypeScale.small, weight: .semiBold))
                .foregroundStyle(BrandColors.text.color)
                .accessibilityAddTraits(.isHeader)
            ForEach(GarminKeyLifetime.allCases) { lifetime in
                let selected = model.lifetime == lifetime
                Button {
                    model.choose(lifetime)
                } label: {
                    HStack(spacing: Spacing.step3) {
                        Image(systemName: selected ? "checkmark.circle.fill" : "circle")
                            .foregroundStyle(selected ? BrandColors.accentText.color : BrandColors.textMuted.color)
                            .accessibilityHidden(true)
                        Text(lifetime.label)
                            .font(StrideFont.body(TypeScale.medium))
                            .foregroundStyle(BrandColors.text.color)
                        Spacer(minLength: 0)
                    }
                    .frame(minHeight: Spacing.step10)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(selected ? .isSelected : [])
                .accessibilityIdentifier(GarminConnectID.lifetime(lifetime))
            }
        }
    }
}

/// Picks the exact expiry day: today up to two years ahead, in UTC so the day shown is the day saved.
struct GarminExpiryPicker: View {
    let model: GarminConnectModel
    @Environment(\.dismiss) private var dismiss
    @State private var date = Date()

    private var range: ClosedRange<Date> {
        let start = GarminKeyDates.date(model.today) ?? Date()
        let end = GarminKeyDates.date(model.latestExpiry) ?? start
        return start...max(start, end)
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                DatePicker(
                    GarminConnectText.expiryPickerTitle, selection: $date, in: range, displayedComponents: .date
                )
                .datePickerStyle(.graphical)
                .tint(BrandColors.accentText.color)
                .padding(Spacing.step5)
            }
            .environment(\.timeZone, .gmt)
            .background(BrandColors.background.color.ignoresSafeArea())
            .navigationTitle(GarminConnectText.expiryPickerTitle)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(GarminConnectText.cancel) { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(GarminConnectText.done) {
                        model.pick(expiry: GarminKeyDates.day(date))
                        dismiss()
                    }
                }
            }
        }
        .onAppear { date = GarminKeyDates.date(model.expiry) ?? Date() }
    }
}
