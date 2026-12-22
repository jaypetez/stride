import SwiftUI

/// Accessibility identifiers shared with the tests.
enum MethodsID {
    /// The first block of a section an anchor marks: `methods.section.paces`.
    static func section(_ anchor: String) -> String { "methods.section.\(anchor)" }
    /// A "why?" link to a section: `methods.link.paces`.
    static func link(_ anchor: MethodsAnchor) -> String { "methods.link.\(anchor.id)" }
}

/// The methods page's words (IOS-048), from the `Methods` String Catalog: Android's `plan_why_*` and
/// `plan_methods_title` strings.
enum MethodsText {
    private static func text(_ value: String.LocalizationValue) -> String {
        String(localized: value, table: "Methods")
    }

    static var title: String { text("How Stride sets your paces") }
    static var loadErrorTitle: String { text("Couldn't open the methods page") }
    static var loadErrorMessage: String {
        text("The page ships inside the app but could not be read. Reinstalling Stride restores it.")
    }

    /// The words of the link to a section.
    static func link(_ anchor: MethodsAnchor) -> String {
        switch anchor {
        case .paces: text("Why this pace?")
        case .vdot: text("Where does my VDOT come from?")
        case .caps: text("How the caps work")
        case .season: text("How the season is built")
        }
    }
}

/// A "why?" link to a section of the methods page: a text button at least 48 pt tall that pushes
/// `Route.methods(anchor:)` on the current stack.
struct MethodsLink: View {
    let anchor: MethodsAnchor

    init(_ anchor: MethodsAnchor) {
        self.anchor = anchor
    }

    var body: some View {
        NavigationLink(value: Route.methods(anchor: anchor.id)) {
            Text(MethodsText.link(anchor))
                .multilineTextAlignment(.leading)
                .fixedSize(horizontal: false, vertical: true)
        }
        .buttonStyle(.strideText)
        .accessibilityIdentifier(MethodsID.link(anchor))
    }
}

/// The methods route (Android `MethodsFlow`): reads the bundled page, then shows it opened at `anchor`.
struct MethodsScreen: View {
    let anchor: String?
    @State private var document: MethodsDocument?
    @State private var failed = false

    var body: some View {
        Group {
            if let document {
                MethodsScreenContent(document: document, anchor: anchor)
            } else if failed {
                MethodsMessage()
            } else {
                ProgressView()
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .task {
            guard document == nil else { return }
            if let page = MethodsPage.bundled() {
                document = page
            } else {
                failed = true
            }
        }
    }
}

/// The page, scrolled to `anchor` (Android `MethodsScreen`). In-page links scroll; code links open on GitHub.
struct MethodsScreenContent: View {
    let document: MethodsDocument
    let anchor: String?
    @State private var target: Int?
    /// Reduce Motion (IOS-061): a link within the page jumps to its section instead of scrolling there.
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        ScrollViewReader { proxy in
            ScrollView {
                VStack(alignment: .leading, spacing: Spacing.step4) {
                    ForEach(Array(document.blocks.enumerated()), id: \.offset) { index, block in
                        section(MethodsBlockView(block: block), at: index)
                            .id(index)
                    }
                }
                .padding(Spacing.step5)
                .frame(maxWidth: 760, alignment: .leading)
                .frame(maxWidth: .infinity)
            }
            .onAppear {
                if anchor != nil {
                    proxy.scrollTo(document.index(of: anchor), anchor: .top)
                }
            }
            .onChange(of: anchor) { _, newAnchor in
                // A deep link to another section while the page is open.
                proxy.scrollTo(document.index(of: newAnchor), anchor: .top)
            }
            .onChange(of: target) { _, index in
                guard let index else { return }
                withAnimation(reduceMotion ? nil : .default) {
                    proxy.scrollTo(index, anchor: .top)
                }
                target = nil
            }
        }
        .tint(BrandColors.accentText.color)
        .environment(\.openURL, OpenURLAction { url in follow(url) })
        .background(BrandColors.background.color.ignoresSafeArea())
        .navigationTitle(MethodsText.title)
        .navigationBarTitleDisplayMode(.inline)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(Route.methods(anchor: nil).screenID)
    }

    @ViewBuilder
    private func section(_ view: MethodsBlockView, at index: Int) -> some View {
        if let id = document.anchor(at: index) {
            view.accessibilityIdentifier(MethodsID.section(id))
        } else {
            view
        }
    }

    /// An in-page link scrolls to its anchor; any other link opens in the browser.
    private func follow(_ url: URL) -> OpenURLAction.Result {
        switch MethodsInline.target(of: url) {
        case .anchor(let id):
            if let index = document.anchors[id] {
                target = index
            }
            return .handled
        case .external(let absolute):
            return .systemAction(absolute)
        case nil:
            return .discarded
        }
    }
}

/// One block of the page in the brand's type: headings, paragraphs, list items and tables.
struct MethodsBlockView: View {
    let block: MethodsBlock

    var body: some View {
        switch block {
        case .heading(let level, let text):
            Text(MethodsInline.attributed(text))
                .font(StrideFont.display(Self.headingStep(level)))
                .foregroundStyle(BrandColors.text.color)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.top, Spacing.step3)
                .accessibilityAddTraits(.isHeader)
        case .paragraph(let text):
            MethodsRichText(text: text)
        case .listItem(let marker, let text, let depth):
            MethodsRichText(text: text, marker: marker == "-" || marker == "*" ? "•" : marker)
                .padding(.leading, depth > 0 ? Spacing.step6 : Spacing.step0)
        case .table(let header, let rows):
            MethodsTableView(header: header, rows: rows)
        }
    }

    /// The page title, its sections and their subsections step down the type scale.
    private static func headingStep(_ level: Int) -> TypeStep {
        switch level {
        case ...1: TypeScale.xxxLarge
        case 2: TypeScale.xxLarge
        default: TypeScale.xLarge
        }
    }
}

/// Inline Markdown in the body face, full-contrast, wrapping; a list item's marker leads the same text so VoiceOver
/// reads it with the item.
struct MethodsRichText: View {
    let text: String
    var marker: String?
    var step: TypeStep = TypeScale.medium

    private var attributed: AttributedString {
        let content = MethodsInline.attributed(text)
        guard let marker else { return content }
        var line = AttributedString("\(marker)  ")
        line.append(content)
        return line
    }

    var body: some View {
        Text(attributed)
            .font(StrideFont.body(step))
            .foregroundStyle(BrandColors.text.color)
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// A table as one card per row, "Header: value" lines (Android's `TableView`): it reads on a phone at the largest
/// text size and in VoiceOver, where a wide grid would clip.
struct MethodsTableView: View {
    let header: [String]
    let rows: [[String]]

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step3) {
            ForEach(Array(rows.enumerated()), id: \.offset) { _, row in
                VStack(alignment: .leading, spacing: Spacing.step1) {
                    ForEach(Array(lines(row).enumerated()), id: \.offset) { _, line in
                        MethodsRichText(text: line, step: TypeScale.small)
                    }
                }
                .padding(.horizontal, Spacing.step4)
                .padding(.vertical, Spacing.step3)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(BrandColors.surface.color, in: RoundedRectangle(cornerRadius: Radius.medium))
                .overlay {
                    RoundedRectangle(cornerRadius: Radius.medium)
                        .strokeBorder(BrandColors.border.color, lineWidth: 1)
                }
            }
        }
    }

    /// A row's non-empty cells, each led by its column's header in bold.
    private func lines(_ row: [String]) -> [String] {
        row.enumerated().compactMap { column, cell in
            guard !cell.isEmpty else { return nil }
            let title = column < header.count ? header[column] : ""
            return title.isEmpty ? cell : "**\(title):** \(cell)"
        }
    }
}

/// The page could not be read: a message, no retry (the bundle will not change until the app is reinstalled).
struct MethodsMessage: View {
    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step3) {
            Text(MethodsText.loadErrorTitle)
                .font(StrideFont.body(TypeScale.large, weight: .semiBold))
                .foregroundStyle(BrandColors.text.color)
                .accessibilityAddTraits(.isHeader)
            Text(MethodsText.loadErrorMessage)
                .font(StrideFont.body(TypeScale.medium))
                .foregroundStyle(BrandColors.text.color)
                .fixedSize(horizontal: false, vertical: true)
        }
        .padding(Spacing.step5)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .background(BrandColors.background.color.ignoresSafeArea())
        .navigationTitle(MethodsText.title)
        .navigationBarTitleDisplayMode(.inline)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(Route.methods(anchor: nil).screenID)
    }
}
