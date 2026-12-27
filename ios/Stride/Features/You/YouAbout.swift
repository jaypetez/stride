import StrideEngine
import SwiftUI

/// You → About and licences (Android `AboutScreen`): the version, the promises, and what Stride is built on.
struct YouAbout: View {
    let data: YouPageData

    @ScaledMetric private var markSize: CGFloat = 88

    var body: some View {
        VStack(spacing: FloodlitSpacing.large) {
            Image("LaunchMark")
                .resizable()
                .scaledToFit()
                .frame(width: markSize, height: markSize)
                .accessibilityHidden(true)
            YouHeading(text: YouText.version(data.state.version))
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, FloodlitSpacing.xLarge)
        RowGroup {
            GroupItem {
                YouHeading(text: YouText.privacy)
                YouBody(text: YouText.privacyNote)
            }
            GroupItem {
                YouHeading(text: YouText.notMedical)
                YouBody(text: StrideEngine.shared.healthDisclaimer)
            }
            NavigationLink(value: Route.licences) { LinkRowLabel(YouText.licences) }
                .buttonStyle(.floodlitPress)
                .accessibilityIdentifier(YouID.licences)
        }
        YouHint(text: YouText.garminAttribution)
    }
}
