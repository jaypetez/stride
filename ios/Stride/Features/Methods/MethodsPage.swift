import Foundation

// The methods page behind every "why this pace?" link (IOS-048, Android `MethodsPage`, PLAN-066), offline:
// docs/science/daniels.md is copied into the app bundle at build time by the Stride target's resources build phase
// (ios/project.yml), so it can never drift from the repo. `MethodsPageTests` compares the bundled bytes with the
// source file, and scripts/science-docs.test.ts checks every `daniels.md#…` reference below against the page.
//
// This file only splits Markdown into blocks: the page's numbers are text written in the repo, not computed here.

/// Where the bundled page is found: `daniels.md` in the app bundle.
enum MethodsPage {
    static let resource = "daniels"
    static let resourceExtension = "md"

    /// Where relative links on the page point: the page's own file on GitHub, so `../../packages/…` opens the code.
    static let repoPage = URL(string: "https://github.com/jaypetez/stride/blob/main/docs/science/daniels.md")

    /// The bundled page's URL, if the bundle has it.
    static func url(in bundle: Bundle = .main) -> URL? {
        bundle.url(forResource: resource, withExtension: resourceExtension)
    }

    /// The bundled page, parsed; nil if it is missing or unreadable.
    static func bundled(in bundle: Bundle = .main) -> MethodsDocument? {
        guard let url = url(in: bundle), let markdown = try? String(contentsOf: url, encoding: .utf8) else {
            return nil
        }
        return MethodsDocument.parse(markdown)
    }
}

/// Sections of the methods page the app links to: the same anchor ids as the web and Android (PLAN-042, PLAN-066).
enum MethodsAnchor: String, CaseIterable, Sendable {
    /// "Why this pace?"
    case paces = "daniels.md#paces"
    /// "Where does my VDOT come from?"
    case vdot = "daniels.md#vdot"
    /// The per-session caps and load guardrails.
    case caps = "daniels.md#caps"
    /// The Daniels season phases I–IV.
    case season = "daniels.md#season"

    /// The anchor id on the page (`paces`).
    var id: String {
        String(rawValue.split(separator: "#").last ?? "")
    }

    /// The anchor with this id, if the app links to it.
    static func of(_ id: String) -> MethodsAnchor? {
        allCases.first { $0.id == id }
    }
}

/// One block of the page.
enum MethodsBlock: Equatable, Sendable {
    case heading(level: Int, text: String)
    case paragraph(String)
    /// A list item; `depth` 0 at the margin, 1 when indented under another item.
    case listItem(marker: String, text: String, depth: Int)
    /// A table: its header row and its body rows.
    case table(header: [String], rows: [[String]])
}

/// The parsed page: its blocks and, per `<a id="…"></a>` anchor, the index of the block it marks.
struct MethodsDocument: Equatable, Sendable {
    let blocks: [MethodsBlock]
    let anchors: [String: Int]

    /// The block an anchor opens at (0, the top, when it is unknown).
    func index(of anchor: String?) -> Int {
        guard let anchor, let index = anchors[anchor], index < blocks.count else { return 0 }
        return index
    }

    /// The anchor that marks a block, if any.
    func anchor(at index: Int) -> String? {
        anchors.first { $0.value == index }?.key
    }

    /// Parses the subset of Markdown the methods page uses: headings, paragraphs, (nested) lists, pipe tables and
    /// `<a id>` anchors. Inline markup stays in the text, for `MethodsInline`. The same rules as Android's
    /// `parseMethodsPage`.
    static func parse(_ markdown: String) -> MethodsDocument {
        var parser = MethodsParser()
        for raw in markdown.replacingOccurrences(of: "\r\n", with: "\n").components(separatedBy: "\n") {
            parser.read(raw)
        }
        parser.flush()
        return MethodsDocument(blocks: parser.blocks, anchors: parser.anchors)
    }
}

/// A list item while the parser collects its continuation lines.
private struct MethodsOpenItem {
    let marker: String
    let text: String
    let depth: Int
}

/// One pass over the page's lines, one branch per block kind.
private struct MethodsParser {
    var blocks: [MethodsBlock] = []
    var anchors: [String: Int] = [:]
    private var paragraph = ""
    private var item: MethodsOpenItem?
    private var table: [[String]]?

    mutating func flush() {
        let text = paragraph.trimmingCharacters(in: .whitespaces)
        if !text.isEmpty {
            blocks.append(.paragraph(text))
        }
        paragraph = ""
        if let open = item {
            blocks.append(.listItem(marker: open.marker, text: open.text, depth: open.depth))
        }
        item = nil
        if let rows = table, let header = rows.first {
            blocks.append(.table(header: header, rows: Array(rows.dropFirst())))
        }
        table = nil
    }

    mutating func read(_ raw: String) {
        var line = raw
        while line.last?.isWhitespace == true {
            line.removeLast()
        }
        let trimmed = line.trimmingCharacters(in: .whitespaces)
        if let id = Self.anchorID(trimmed) {
            flush()
            anchors[id] = blocks.count
        } else if trimmed.isEmpty {
            flush()
        } else if trimmed.hasPrefix("|") {
            if table == nil {
                flush()
            }
            var rows = table ?? []
            if !Self.isTableSeparator(trimmed) {
                rows.append(Self.cells(trimmed))
            }
            table = rows
        } else if let heading = Self.heading(trimmed) {
            flush()
            blocks.append(heading)
        } else if let listItem = Self.listItem(line) {
            flush()
            item = listItem
        } else {
            append(Self.strippingTags(trimmed).trimmingCharacters(in: .whitespaces))
        }
    }

    private mutating func append(_ text: String) {
        guard !text.isEmpty else { return }
        if let open = item {
            item = MethodsOpenItem(marker: open.marker, text: "\(open.text) \(text)", depth: open.depth)
        } else {
            paragraph = paragraph.isEmpty ? text : "\(paragraph) \(text)"
        }
    }

    /// `<a id="paces"></a>` gives `paces`.
    static func anchorID(_ line: String) -> String? {
        let prefix = "<a id=\""
        let suffix = "\"></a>"
        guard line.hasPrefix(prefix), line.hasSuffix(suffix), line.count > prefix.count + suffix.count else {
            return nil
        }
        let id = line.dropFirst(prefix.count).dropLast(suffix.count)
        let allowed = CharacterSet.alphanumerics.union(CharacterSet(charactersIn: "_-"))
        guard id.unicodeScalars.allSatisfy({ allowed.contains($0) }) else { return nil }
        return String(id)
    }

    /// `## Training paces` gives a level-2 heading.
    static func heading(_ line: String) -> MethodsBlock? {
        let hashes = line.prefix { $0 == "#" }
        guard (1...6).contains(hashes.count) else { return nil }
        let rest = line.dropFirst(hashes.count)
        guard let first = rest.first, first.isWhitespace else { return nil }
        return .heading(level: hashes.count, text: rest.trimmingCharacters(in: .whitespaces))
    }

    /// `- text`, `* text` or `1. text`, indented or not.
    static func listItem(_ line: String) -> MethodsOpenItem? {
        let indent = line.prefix { $0 == " " || $0 == "\t" }
        let rest = line.dropFirst(indent.count)
        let marker: Substring
        if rest.hasPrefix("- ") || rest.hasPrefix("* ") {
            marker = rest.prefix(1)
        } else {
            let digits = rest.prefix { $0.isASCII && $0.isNumber }
            guard !digits.isEmpty, rest.dropFirst(digits.count).hasPrefix(". ") else { return nil }
            marker = rest.prefix(digits.count + 1)
        }
        let text = rest.dropFirst(marker.count).trimmingCharacters(in: .whitespaces)
        guard !text.isEmpty else { return nil }
        return MethodsOpenItem(marker: String(marker), text: text, depth: indent.isEmpty ? 0 : 1)
    }

    /// `|---|:---:|` separates a table's header from its body.
    static func isTableSeparator(_ line: String) -> Bool {
        line.contains("---") && line.allSatisfy { "|-: ".contains($0) }
    }

    static func cells(_ line: String) -> [String] {
        var body = Substring(line.trimmingCharacters(in: .whitespaces))
        if body.hasPrefix("|") {
            body = body.dropFirst()
        }
        if body.hasSuffix("|") {
            body = body.dropLast()
        }
        return body.split(separator: "|", omittingEmptySubsequences: false)
            .map { $0.trimmingCharacters(in: .whitespaces) }
    }

    /// Drops inline HTML tags (`<br>`), as Android does.
    static func strippingTags(_ text: String) -> String {
        var out = ""
        var inTag = false
        for character in text {
            if character == "<" {
                inTag = true
            } else if character == ">" && inTag {
                inTag = false
            } else if !inTag {
                out.append(character)
            }
        }
        return out
    }
}

/// Inline Markdown (bold, italic, code, links) as an attributed string, and where its links go.
enum MethodsInline {
    /// The text with its inline markup applied; the plain text if it does not parse.
    static func attributed(_ text: String) -> AttributedString {
        let options = AttributedString.MarkdownParsingOptions(
            interpretedSyntax: .inlineOnlyPreservingWhitespace, failurePolicy: .returnPartiallyParsedIfPossible)
        return (try? AttributedString(markdown: text, options: options)) ?? AttributedString(text)
    }

    /// Where a tapped link goes.
    enum Target: Equatable {
        /// An anchor on this page: scroll to it.
        case anchor(String)
        /// Anything else, as an absolute URL: open it in the browser.
        case external(URL)
    }

    /// `#vdot` stays on the page; `https://…` is kept; a relative path resolves against the page on GitHub.
    static func target(of url: URL) -> Target? {
        let link = url.relativeString
        if link.hasPrefix("#") {
            return .anchor(String(link.dropFirst()))
        }
        if url.scheme != nil {
            return .external(url)
        }
        guard let resolved = URL(string: link, relativeTo: MethodsPage.repoPage)?.absoluteURL else { return nil }
        return .external(resolved)
    }
}
