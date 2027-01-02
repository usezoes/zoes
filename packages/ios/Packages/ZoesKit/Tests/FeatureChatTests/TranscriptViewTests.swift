import Fixtures
import Stores
import Testing
@testable import FeatureChat

@MainActor
struct TranscriptViewTests {
    let host = HostModel.offline(hello: Sample.hello, messages: [])

    private func transcript(_ agent: String, _ links: TranscriptLinks, startAt: String? = nil) -> TranscriptView {
        TranscriptView(store: host.chat(agent), links: links, showDetails: { _ in }, showCall: { _ in }, startAt: startAt)
    }

    @Test("a chat screen drawn again leaves its transcript alone")
    func drawnAgain() {
        let links = TranscriptLinks()
        #expect(transcript("a", links) == transcript("a", links))
        #expect(transcript("a", links) != transcript("b", links))
        #expect(transcript("a", links) != transcript("a", links, startAt: "row"))
    }

    @Test("a row of a transcript left alone still opens what the chat screen last gave it")
    func latestLinks() {
        let links = TranscriptLinks()
        var opened: [String] = []
        links.update(openLink: { _ in }, openAgent: { opened.append("old " + $0) })
        let row = transcript("a", links).rowActions
        links.update(openLink: { _ in }, openAgent: { opened.append("new " + $0) })
        row.openAgent("call")
        #expect(opened == ["new call"])
    }
}
