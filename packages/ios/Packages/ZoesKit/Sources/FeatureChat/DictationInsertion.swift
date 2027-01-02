import Foundation

/// Every partial transcript replaces the same UTF-8 selection in the draft we started with.
struct DictationInsertion {
    private let draft: String
    private let before: Substring
    private let after: Substring

    init(_ draft: String, from: Int? = nil, to: Int) {
        func index(_ offset: Int) -> String.Index? {
            draft.utf8.index(draft.startIndex, offsetBy: offset, limitedBy: draft.endIndex)?.samePosition(in: draft)
        }
        let end = index(to) ?? draft.endIndex
        let start = min(from.flatMap(index) ?? end, end)
        self.draft = draft
        before = draft[..<start]
        after = draft[end...]
    }

    func inserting(_ words: String) -> (text: String, caret: Int) {
        let text = words.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { return (draft, draft.utf8.count - after.utf8.count) }
        let lead = before.last?.isWhitespace == false ? " " : ""
        let trail = after.first.map { $0.isLetter || $0.isNumber } == true ? " " : ""
        let through = String(before) + lead + text + trail
        return (through + after, through.utf8.count)
    }
}
