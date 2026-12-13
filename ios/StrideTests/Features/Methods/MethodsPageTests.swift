import CryptoKit
import Foundation
import Testing

@testable import Stride

/// The bundled methods page (IOS-048): it is the repo's `docs/science/daniels.md` byte for byte, it has every anchor
/// the app links to, and its Markdown splits into the blocks the screen draws.
@Suite("Methods page")
struct MethodsPageTests {
    /// `docs/science/daniels.md` in the checkout this test was built from.
    private static var sourcePage: URL {
        var root = URL(fileURLWithPath: #filePath)
        for _ in 0..<5 {
            root = root.deletingLastPathComponent()
        }
        return root.appendingPathComponent("docs/science/daniels.md")
    }

    private static func hash(_ data: Data) -> String {
        SHA256.hash(data: data).map { String($0, radix: 16) }.joined(separator: ":")
    }

    @Test("The bundled page is docs/science/daniels.md, byte for byte")
    func bundledPageIsTheRepoPage() throws {
        let bundled = try #require(MethodsPage.url())
        let bundledData = try Data(contentsOf: bundled)
        let sourceData = try Data(contentsOf: Self.sourcePage)
        #expect(!sourceData.isEmpty)
        #expect(Self.hash(bundledData) == Self.hash(sourceData))
    }

    @Test("Every anchor the app links to is on the page and opens at a heading")
    func everyLinkedAnchorExists() throws {
        let document = try #require(MethodsPage.bundled())
        #expect(MethodsAnchor.allCases.count >= 4)
        for anchor in MethodsAnchor.allCases {
            let index = try #require(document.anchors[anchor.id], "#\(anchor.id) is on the page")
            #expect(index < document.blocks.count)
            guard case .heading = document.blocks[index] else {
                Issue.record("#\(anchor.id) does not open at a heading")
                continue
            }
            #expect(document.index(of: anchor.id) == index)
            #expect(document.anchor(at: index) == anchor.id)
        }
    }

    @Test("Deep links open the same anchors the screen links to")
    func deepLinkAnchorsMatch() {
        #expect(DeepLink.methodsAnchors == Set(MethodsAnchor.allCases.map(\.id)))
        #expect(DeepLink.methodsAnchors == ["paces", "vdot", "caps", "season"])
        #expect(MethodsAnchor.of("vdot") == .vdot)
        #expect(MethodsAnchor.of("nowhere") == nil)
    }

    @Test("Every in-page link on the page points at an anchor that exists")
    func inPageLinksResolve() throws {
        let markdown = try String(contentsOf: Self.sourcePage, encoding: .utf8)
        let document = MethodsDocument.parse(markdown)
        var targets: [String] = []
        for part in markdown.components(separatedBy: "](#").dropFirst() {
            targets.append(String(part.prefix { $0 != ")" }))
        }
        #expect(!targets.isEmpty)
        for target in targets {
            #expect(document.anchors[target] != nil, "#\(target)")
        }
    }

    @Test("An unknown anchor opens at the top")
    func unknownAnchorOpensAtTop() {
        let document = MethodsDocument.parse("# Title\n\n<a id=\"one\"></a>\n\n## One\n")
        #expect(document.index(of: nil) == 0)
        #expect(document.index(of: "missing") == 0)
        #expect(document.index(of: "one") == 1)
    }

    @Test("Headings, paragraphs, lists, tables and anchors split into blocks")
    func parsesBlocks() {
        let markdown = """
            # Title

            First line
            joined <br> here.

            <a id="paces"></a>

            ## Paces

            - one
              continued
              - nested
            1. numbered

            | Pace | Per km |
            |---|:---:|
            | E | 4:56 |
            | M | |
            """
        let document = MethodsDocument.parse(markdown)
        let expected: [MethodsBlock] = [
            .heading(level: 1, text: "Title"),
            .paragraph("First line joined  here."),
            .heading(level: 2, text: "Paces"),
            .listItem(marker: "-", text: "one continued", depth: 0),
            .listItem(marker: "-", text: "nested", depth: 1),
            .listItem(marker: "1.", text: "numbered", depth: 0),
            .table(header: ["Pace", "Per km"], rows: [["E", "4:56"], ["M", ""]]),
        ]
        #expect(document.blocks == expected)
        #expect(document.anchors == ["paces": 2])
    }

    @Test("In-page links scroll, code links open the file on GitHub, web links stay as they are")
    func linkTargets() throws {
        let anchor = try #require(URL(string: "#vdot"))
        #expect(MethodsInline.target(of: anchor) == .anchor("vdot"))

        let code = try #require(URL(string: "../../packages/core/src/science/daniels.ts"))
        let github = try #require(
            URL(string: "https://github.com/jaypetez/stride/blob/main/packages/core/src/science/daniels.ts"))
        #expect(MethodsInline.target(of: code) == .external(github))

        let web = try #require(URL(string: "https://example.org/paper#p3"))
        #expect(MethodsInline.target(of: web) == .external(web))
    }

    @Test("Inline Markdown keeps its text and its links")
    func inlineMarkdown() {
        let text = MethodsInline.attributed("**Bold** and [`danielsPaces`](#paces) and *italic*")
        #expect(String(text.characters) == "Bold and danielsPaces and italic")
        let links = text.runs.compactMap { $0.link }
        #expect(links.map(\.relativeString) == ["#paces"])
    }
}
