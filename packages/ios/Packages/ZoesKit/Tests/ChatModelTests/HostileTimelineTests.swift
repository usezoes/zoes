import Foundation
import Testing
import Wire
@testable import ChatModel

struct HostileTimelineTests {
    @Test("a duration near Int.max doesn't overflow", arguments: [
        #"{"kind":"result","ok":true,"durationMs":9223372036854775807}"#,
        #"{"kind":"tool","call":{"toolUseId":"u","name":"Bash","detail":{"kind":"shell","command":"x"},"status":"ok","durationMs":9223372036854775807}}"#,
    ])
    func hugeDuration(_ json: String) async {
        await #expect(processExitsWith: .success) { [json] in
            let t = fold([item(1, #"{"kind":"user","text":"a"}"#), item(2, json), item(3, #"{"kind":"result","ok":true,"durationMs":1}"#), item(4, #"{"kind":"assistant","text":"hi"}"#)])
            _ = rows(t, pending: 0, sending: false)
            precondition(t.turns.allSatisfy { ($0.end?.durationMs ?? 0) < Int.max / 2 })
        }
    }

    @Test("a time at either end of Int doesn't overflow", arguments: [Int.max, Int.min])
    func hugeTime(_ ts: Int) async {
        await #expect(processExitsWith: .success) { [ts] in
            let bodies = [
                #""kind":"user","text":"a""#,
                #""kind":"tool","call":{"toolUseId":"u","name":"Bash","detail":{"kind":"shell","command":"x"},"status":"ok","durationMs":5}"#,
                #""kind":"result","ok":true,"durationMs":5"#,
                #""kind":"assistant","text":"hi""#,
            ]
            let items = try bodies.enumerated().map { i, body in
                try JSONDecoder().decode(TimelineItem.self, from: Data(#"{"id":"i\#(i)","seq":\#(i + 1),"ts":\#(ts),\#(body)}"#.utf8))
            }
            let t = fold(items)
            _ = rows(t, pending: 0, sending: false)
            precondition((0...1 << 48).contains(t.turns[0].prompt!.at))
        }
    }

    @Test("the tokens of a reply's turns add up without overflowing")
    func hugeUsage() async {
        await #expect(processExitsWith: .success) {
            let done = #"{"kind":"result","ok":true,"durationMs":1,"usage":{"inputTokens":9223372036854775807,"outputTokens":1}}"#
            let t = fold([item(1, #"{"kind":"user","text":"a"}"#), item(2, done), item(3, #"{"kind":"user","text":"b"}"#), item(4, done)])
            precondition(worked(t, 0..<t.turns.count)!.usage!.input > 0)
        }
    }

    @Test("a token count near Int.max reads as a full window")
    func hugeTokenCount() async {
        await #expect(processExitsWith: .success) {
            precondition(ContextMeter.percent(Int.max / 50, 200_000) == 100)
            precondition(ContextMeter.percent(Int.max / 2, Int.max) == 49)
        }
    }

    @Test("sub-agents nested thousands deep don't overflow the stack")
    func deepSubAgents() async {
        await #expect(processExitsWith: .success) {
            let items = (0..<3000).map { i in
                item(i + 1, #"{"kind":"tool",\#(i > 0 ? #""parentToolUseId":"a\#(i - 1)","# : "")"call":{"toolUseId":"a\#(i)","name":"Task","detail":{"kind":"task","description":"d"},"status":"running"}}"#)
            }
            _ = rows(fold(items), pending: 0, sending: false)
        }
    }
}
