import Foundation
import Testing
@testable import Wire

struct HostileJSONTests {
    static func toolFrame(_ depth: Int, _ open: String, _ close: String) -> Data {
        let input = String(repeating: open, count: depth) + "1" + String(repeating: close, count: depth)
        return Data(#"{"type":"agent.timeline","agentId":"a","epoch":1,"items":[{"id":"i","seq":1,"ts":1,"kind":"tool","call":{"toolUseId":"c","name":"mcp","status":"ok","detail":{"kind":"other","name":"mcp","input":\#(input)}}}],"hasOlder":false,"maxSeq":1}"#.utf8)
    }

    @Test("a tool's input nested hundreds deep decodes on a connection's 512 KB stack", arguments: [["{\"k\":", "}"], ["[", "]"]])
    func deepToolInput(_ brackets: [String]) async {
        await #expect(processExitsWith: .success) { [brackets] in
            _ = try ServerFrame.decode(Self.toolFrame(490, brackets[0], brackets[1])).hashValue
        }
    }

    @Test("values are kept down to the depth limit")
    func ordinaryDepth() throws {
        let value = try JSONDecoder().decode(JSONValue.self, from: Data(#"{"a":[{"b":{"c":"d"}}]}"#.utf8))
        #expect(value == .object(["a": .array([.object(["b": .object(["c": .string("d")])])])]))
    }
}
