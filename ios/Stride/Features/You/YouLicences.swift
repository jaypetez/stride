import SwiftUI

/// One piece of third-party software or art the iOS app ships with.
struct YouLicence: Identifiable, Equatable {
    let name: String
    let licence: String
    let url: String

    var id: String { name }
    /// What VoiceOver reads: the name without a dotted identifier's dots ("kotlinx serialization"), then the licence.
    var spokenLabel: String { "\(name.replacingOccurrences(of: ".", with: " ")), \(licence)" }
}

/// You → Open-source licences (IOS-050, Android `LICENCES`): everything `THIRD_PARTY_NOTICES.md` says the iOS app
/// bundles, the Swift packages it links (`ios/project.yml`) and the Kotlin libraries inside the shared engine.
/// Static: update it when dependencies change (`scripts/ios-licences.test.ts` holds it to the notices file).
enum YouLicences {
    static let all = [
        YouLicence(
            name: "Garmin FIT SDK (FIT Swift SDK)",
            licence: "FIT Protocol License (Flexible and Interoperable Data Transfer)",
            url: "https://developer.garmin.com/fit/download/"),
        YouLicence(
            name: "swift-collections", licence: "Apache License 2.0",
            url: "https://github.com/apple/swift-collections"),
        YouLicence(name: "GRDB", licence: "MIT License", url: "https://github.com/groue/GRDB.swift"),
        YouLicence(
            name: "Kotlin standard library", licence: "Apache License 2.0", url: "https://github.com/JetBrains/kotlin"),
        YouLicence(
            name: "kotlinx.serialization", licence: "Apache License 2.0",
            url: "https://github.com/Kotlin/kotlinx.serialization"),
        YouLicence(
            name: "kotlinx-datetime", licence: "Apache License 2.0", url: "https://github.com/Kotlin/kotlinx-datetime"),
        YouLicence(name: "Inter typeface", licence: "SIL Open Font License 1.1", url: "https://github.com/rsms/inter"),
        YouLicence(
            name: "Barlow Condensed typeface", licence: "SIL Open Font License 1.1",
            url: "https://github.com/jpt/barlow"),
        YouLicence(name: "Phosphor Icons", licence: "MIT License", url: "https://phosphoricons.com"),
    ]
}

/// The licences list.
struct YouLicencesScreen: View {
    var body: some View {
        List(YouLicences.all) { item in
            YouLicenceRow(item: item)
                .listRowBackground(FloodlitColors.background.color)
        }
        .listStyle(.plain)
        .scrollContentBackground(.hidden)
        .background(FloodlitColors.background.color.ignoresSafeArea())
        .navigationTitle(YouText.licences)
        .navigationBarTitleDisplayMode(.inline)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(Route.licences.screenID)
    }
}

/// One licence: the whole row opens the project's website, so its tap target is the row, and VoiceOver reads the
/// name and the licence rather than the raw address.
struct YouLicenceRow: View {
    let item: YouLicence

    var body: some View {
        if let url = URL(string: item.url) {
            Link(destination: url) { text(showsURL: true) }
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(item.spokenLabel)
                .accessibilityHint(YouText.licenceLinkHint)
                .accessibilityAddTraits(.isLink)
        } else {
            text(showsURL: false)
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(item.spokenLabel)
        }
    }

    private func text(showsURL: Bool) -> some View {
        VStack(alignment: .leading, spacing: Spacing.step1) {
            Text(item.name)
                .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                .foregroundStyle(FloodlitColors.text.color)
            Text(item.licence)
                .font(StrideFont.body(TypeScale.small))
                .foregroundStyle(FloodlitColors.textMuted.color)
            if showsURL {
                Text(item.url)
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(FloodlitColors.action.color)
            }
        }
        .padding(.vertical, Spacing.step2)
        .frame(maxWidth: .infinity, minHeight: Spacing.step10, alignment: .leading)
        .contentShape(Rectangle())
    }
}
