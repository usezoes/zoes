import Testing
import Wire
@testable import ChatModel

private func text(_ name: String, _ detail: ToolDetail) -> RequestText {
    RequestText(PermissionRequest(requestId: "r", agentId: "a", toolName: name, detail: detail))
}

@Test("a request is titled by what the agent said it does and shows the exact command")
func aRequestShowsTheExactCommand() {
    let said = text("Bash", .shell(command: "rm -rf build", description: "Clean the build"))
    #expect(said.title == "Clean the build" && said.wants == "run this command" && said.subject == "rm -rf build")
    #expect(text("Bash", .shell(command: "ls", description: " ")).title == "Run a command")
}

@Test("a request for another tool shows the input it would run with")
func anotherToolShowsItsInput() {
    let query = text("mcp__db__query", .other(name: "mcp__db__query", input: .object(["sql": .string("drop table users")]), description: nil))
    #expect(query.title == "Use mcp__db__query" && query.subject.contains("drop table users"))
}

@Test("an edit names its file and carries its changes")
func anEditCarriesItsChanges() {
    let diff = FileDiff(lines: [DiffLine(kind: .add, text: "a")], additions: 1, deletions: 0)
    let edit = text("Edit", .edit(path: "src/wallet/retry.ts", diff: diff))
    #expect(edit.title == "Edit retry.ts" && edit.subject == "src/wallet/retry.ts" && edit.diff == diff)
}

@Test("a skill is asked for by its name, with its changes only when it takes the place of one")
func aSkillIsAskedForByItsName() {
    let diff = FileDiff(lines: [DiffLine(kind: .add, text: "a")], additions: 1, deletions: 0)
    func ask(was: String?) -> RequestText {
        RequestText(
            PermissionRequest(
                requestId: "r", agentId: "a", toolName: "skill", detail: .edit(path: "triage", diff: diff),
                skill: BotSkillProposal(id: "p", name: "triage", when: "A crash comes in", text: "a", was: was)))
    }
    #expect(ask(was: nil).title == "Add the skill triage?" && ask(was: nil).diff == nil)
    #expect(ask(was: "b").title == "Change the skill triage?" && ask(was: "b").wants == "change this skill" && ask(was: "b").diff == diff)
}

@Test("a change to a bot is asked for by the name it has, with what would differ")
func aChangeToABotIsAskedForByTheNameItHas() {
    func settings(_ name: String, _ access: String) -> BotDraft.Settings {
        .init(botId: "b", name: name, purpose: "Check.", project: "/w/app", provider: "claude", model: "opus", access: access)
    }
    let changed = BotDraft(now: settings("QA Leader", "auto"), was: settings("QA", "ask"))
    let ask = PermissionRequest(requestId: "r", agentId: "a", toolName: "bot_update", detail: .edit(path: "QA", diff: nil), bot: changed)
    #expect(RequestText(ask).title == "Change the bot QA?" && RequestText(ask).wants == "change this bot")
    #expect(BotDraftText.lines(changed).map { [$0.label, $0.was, $0.now] } == [["Name", "QA", "QA Leader"], ["Access", "Ask", "Auto"]])
    #expect(RequestText.answered(ask, allowed: true) == "You allowed changing the bot" && RequestText.answered(ask, allowed: false) == "You didn't change the bot")
}
