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

    @Test("nesting people write is still highlighted to the end")
    func ordinaryNesting() {
        let code = String(repeating: "$(echo ", count: 10) + "'x'" + String(repeating: ")", count: 10)
        #expect(Highlighter.spans(code, language: "sh").contains { $0.kind == .string })
    }
}
