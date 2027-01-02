import SwiftUI
import Testing
@testable import FeatureChat

struct LongPromptTests {
    @Test("a prompt with thousands of code spans and links draws", arguments: ["`a` ", "see https://a.co/x "])
    func manySegments(_ piece: String) async {
        await #expect(processExitsWith: .success) { [piece] in
            await MainActor.run {
                _ = ImageRenderer(content: BubbleText(text: String(repeating: piece, count: 2000)).frame(width: 300)).cgImage
            }
        }
    }
}
