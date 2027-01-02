import Testing
@testable import MarkdownModel

/// Exit tests run off the main thread, on the 512 KB stack a background parse gets.
struct HostileMarkdownTests {
    @Test("nesting far past what anyone writes reads as text instead of overflowing the stack", arguments: [
        String(repeating: ">", count: 5000) + " a",
        String(repeating: "*a **b ", count: 3000) + String(repeating: "** *", count: 3000),
        String(repeating: "<div>", count: 5000) + "a",
        "a " + String(repeating: "<b>", count: 5000) + "b" + String(repeating: "</b>", count: 5000),
    ])
    func deepNestingParses(_ source: String) async {
        await #expect(processExitsWith: .success) { [source] in _ = Markdown.parse(source).blocks.map(\.block).hashValue }
    }

    @Test("text nested past the limit is still there")
    func deepTextIsKept() {
        #expect("\(Markdown.parse(String(repeating: ">", count: 200) + " kept").blocks)".contains("kept"))
        #expect("\(Markdown.parse(String(repeating: "<div>", count: 200) + "kept").blocks)".contains("kept"))
        #expect("\(Markdown.parse(String(repeating: ">", count: 200) + " <div>kept</div>").blocks)".contains("kept"))
    }

    @Test("math fences in HTML nested past the limit read as written")
    func deepMathInHTML() {
        for source in ["<div>\n$$\nx\n$$\n</div>", "    $$\n    x\n    $$"] {
            let quoted = source.split(separator: "\n").map { String(repeating: ">", count: 40) + " " + $0 }.joined(separator: "\n")
            let blocks = "\(Markdown.parse(quoted).blocks)"
            #expect(blocks.contains("$$"))
            #expect(!blocks.contains(Math.info) && !blocks.contains("```"))
        }
    }

    @Test("an HTML image nested past the limit leaves its alt text")
    func deepImage() {
        #expect("\(Markdown.parse(String(repeating: ">", count: 40) + " a <img src=\"a.png\" alt=\"kept\"> b").blocks)".contains("a kept b"))
    }

    @Test("paragraphs nested past the limit stay apart")
    func deepParagraphs() {
        let quotes = String(repeating: ">", count: 200)
        #expect("\(Markdown.parse("\(quotes) one\n\(quotes)\n\(quotes) two").blocks)".contains("one\\ntwo"))
    }

    @Test("a list or table at the HTML limit keeps its text", arguments: 26...36)
    func deepHTMLStructure(_ depth: Int) {
        let divs = String(repeating: "<div>", count: depth)
        #expect("\(Markdown.parse(divs + "<ul><li>kept</li></ul>").blocks)".contains("kept"))
        let nested = "\(Markdown.parse(divs + "<ul><li>before<ol><li>inside</li></ol>after</li></ul>").blocks)"
        #expect(["before", "inside", "after"].allSatisfy(nested.contains))
        #expect("\(Markdown.parse(divs + "<table><tbody><tr><td>kept</td></tr></tbody></table>").blocks)".contains("kept"))
        #expect("\(Markdown.parse(divs + "<table><thead><tbody><tbody><tr><td>kept</td></tr></tbody></table>").blocks)".contains("kept"))
    }

    @Test("markdown and HTML formatting share one limit")
    func mixedNesting() {
        func depth(_ inlines: [MDInline]) -> Int {
            inlines.map { inline in
                switch inline {
                case .strong(let inside), .emphasis(let inside): 1 + depth(inside)
                default: 0
                }
            }.max() ?? 0
        }
        let source = String(repeating: "*a " + String(repeating: "<b>", count: 20), count: 20) + "x" + String(repeating: String(repeating: "</b>", count: 20) + " a*", count: 20)
        guard case .paragraph(let inlines)? = Markdown.parse(source).blocks.first?.block else {
            Issue.record("not a paragraph")
            return
        }
        #expect(depth(inlines) <= Reader.maxDepth)
    }

    @Test("an HTML list can count up from a negative number")
    func negativeListStart() throws {
        guard case .list(let list) = try #require(Markdown.parse("<ol start=\"-2\"><li>a</ol>").blocks.first).block else {
            Issue.record("not a list")
            return
        }
        #expect(list.start == -2)
    }

    @Test("an HTML list starts at a number that can be counted from")
    func hugeListStart() throws {
        guard case .list(let list) = try #require(Markdown.parse("<ol start=\"9223372036854775807\"><li>a<li>b</ol>").blocks.first).block else {
            Issue.record("not a list")
            return
        }
        #expect(list.start == 999_999_999)
    }

    @Test("an image size that isn't a length is ignored", arguments: ["nan", "inf", "-1", "1e308"])
    func oddImageSize(_ size: String) {
        let image = HTML.image(HTML.Tag(name: "img", attributes: ["src": "a.png", "width": size, "height": "20px"], closing: false, selfClosing: false))
        #expect(image?.width == nil)
        #expect(image?.height == 20)
    }

    @Test("a table as wide as a file keeps only the columns that can be drawn")
    func wideTable() throws {
        let row = { (cell: String) in String(repeating: "|" + cell, count: 3000) + "|\n" }
        guard case .table(let table) = try #require(Markdown.parse(row("a") + row("-") + row("b")).blocks.first).block else {
            Issue.record("not a table")
            return
        }
        #expect(table.alignments.count == HTML.maxColumns)
        #expect(([table.header] + table.rows).allSatisfy { $0.count == HTML.maxColumns })
    }

    @Test("one wide row doesn't widen every row of an HTML table without limit")
    func wideHTMLTable() throws {
        let html = "<table><tr>" + String(repeating: "<td>a</td>", count: 5000) + "</tr>" + String(repeating: "<tr><td>b</td></tr>", count: 10) + "</table>"
        guard case .table(let table) = try #require(Markdown.parse(html).blocks.first).block else {
            Issue.record("not a table")
            return
        }
        #expect(table.header.count == HTML.maxColumns)
        #expect(table.rows.allSatisfy { $0.count == HTML.maxColumns })
    }
}
