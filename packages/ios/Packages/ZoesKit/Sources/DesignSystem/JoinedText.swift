import SwiftUI

extension Text {
    /// `pieces` as one text, joined in halves: SwiftUI resolves joined texts recursively, and a few hundred joined one after
    /// another overflow the stack.
    public static func joined(_ pieces: some RandomAccessCollection<Text>) -> Text {
        guard pieces.count > 1 else { return pieces.first ?? Text(verbatim: "") }
        let half = pieces.index(pieces.startIndex, offsetBy: pieces.count / 2)
        return joined(pieces[..<half]) + joined(pieces[half...])
    }
}
