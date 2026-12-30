import Testing
@testable import Highlight

/// Exit tests run off the main thread, on the 512 KB stack highlighting gets.
struct HostileCodeTests {
    @Test("unclosed nesting doesn't overflow the stack", arguments: [
        ("\"$(", "sh"), ("$(", "sh"), ("`${", "js"), ("\"\\(", "swift"), ("<a>", "tsx"), ("<a b={", "tsx"),
    ])
    func deepNestingHighlights(_ opening: String, _ language: String) async {
        await #expect(processExitsWith: .success) { [opening, language] in
            _ = Highlighter.spans(String(repeating: opening, count: 20_000), language: language)
        }
    }

    @Test("many substitutions side by side aren't nesting", arguments: [
        ("`echo`\n", "sh"), ("$(echo)\n", "sh"), ("\"`echo`\"\n", "sh"), ("`${a}`;\n", "js"), ("<a b={c}></a>;\n", "tsx"), ("\"\\(a)\"\n", "swift"),
    ])
    func sideBySide(_ piece: String, _ language: String) {
        let code = String(repeating: piece, count: 200) + "f(\"x\")"
        #expect(Highlighter.spans(code, language: language).contains { $0.kind == .string && $0.range.upperBound >= code.utf8.count - 1 })
    }

    @Test("nesting people write is still highlighted to the end")
    func ordinaryNesting() {
        let code = String(repeating: "$(echo ", count: 10) + "'x'" + String(repeating: ")", count: 10)
        #expect(Highlighter.spans(code, language: "sh").contains { $0.kind == .string })
    }
}
