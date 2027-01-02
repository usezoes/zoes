package app.zoes.wire

import java.io.File
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** pocketd's own golden frames, so the two sides can't drift apart. */
class GoldenTest {
    private val golden = File("../../pocketd/internal/proto/testdata/golden")

    private fun server(name: String) = ServerFrame.decode(File(golden, "server/$name.json").readText())

    private fun client(name: String): JsonElement = WireJson.parseToJsonElement(File(golden, "client/$name.json").readText())

    private fun sent(id: String, message: ClientMessage): JsonElement = WireJson.parseToJsonElement(ClientFrame(id, message).encoded())

    @Test
    fun `every server golden decodes, known or not`() {
        val files = File(golden, "server").listFiles { f -> f.extension == "json" }!!
        assertTrue(files.size > 100)
        val known = files.count { ServerFrame.decode(it.readText()).message !is ServerMessage.Unknown }
        assertTrue("only $known frames were read as known", known >= 60)
    }

    @Test
    fun `hello ok carries the host and the scopes`() {
        val ok = server("hello_ok_host").message as HelloOk
        assertEquals("mac", ok.hostname)
        assertEquals(HostState(tailnet = true, keepingAwake = false, terminals = true), ok.host)
        val scoped = server("hello_ok_scopes").message as HelloOk
        assertFalse(scoped.scopes.isNullOrEmpty())
    }

    @Test
    fun `an agent list holds summaries with their project and branch`() {
        val frame = server("agent_list")
        assertEquals("l1", frame.id)
        val agent = (frame.message as AgentList).agents.single()
        assertEquals("fix tests", agent.title)
        assertEquals(AgentStatus.IDLE, agent.status)
        assertEquals("pocket", agent.project)
        assertEquals("main", agent.branch)
    }

    @Test
    fun `a timeline's items decode by kind`() {
        val timeline = server("timeline").message as AgentTimeline
        assertTrue(timeline.items.isNotEmpty())
        assertTrue(timeline.items.none { it.body is TimelineBody.Unknown })
    }

    @Test
    fun `a permission request names its tool, its command and its options`() {
        val request = (server("permission_request").message as PermissionAsk).request
        assertEquals("Bash", request.toolName)
        assertEquals(ToolDetail.Shell("rm x", "remove"), request.detail)
        assertEquals(listOf(PermissionOption("always", "Yes, and always allow access to /w")), request.options)
        assertEquals(true, request.feedback)
    }

    @Test
    fun `an error keeps its code`() {
        val error = server("error_scope_denied").message as ServerError
        assertEquals(ErrorCode.SCOPE_DENIED, error.code)
    }

    @Test
    fun `launch replies are interim until the agent is created`() {
        assertTrue(server("agent_creating").message.isInterim)
        assertTrue(server("agent_progress").message.isInterim)
        val created = server("agent_created").message
        assertFalse(created.isInterim)
        assertEquals(AgentCreated("r1", "a1", "t1"), created)
    }

    @Test
    fun `a type this build doesn't know is kept as unknown`() {
        assertEquals(ServerMessage.Unknown("from.the.future"), ServerFrame.decode("""{"type":"from.the.future","x":1}""").message)
    }

    @Test
    fun `hello is written as pocketd reads it`() {
        assertEquals(client("hello_caps"), sent("h1", ClientMessage.Hello("t", "phone", caps = listOf("pair.v1"))))
    }

    @Test
    fun `pair names the platform`() {
        val golden = client("pair")
        val name = golden.toString().substringAfter("\"name\":\"").substringBefore('"')
        val code = golden.toString().substringAfter("\"code\":\"").substringBefore('"')
        val platform = golden.toString().substringAfter("\"platform\":\"").substringBefore('"')
        assertEquals(golden, sent("p1", ClientMessage.Pair(code, name, platform)))
    }

    @Test
    fun `chat verbs are written as pocketd reads them`() {
        assertEquals(client("agent_prompt"), sent("p1", ClientMessage.Prompt("a1", "hi")))
        assertEquals(client("permission_resolve"), sent("r1", ClientMessage.Resolve("q1", Decision.DENY)))
    }

    @Test
    fun `a new session in an existing worktree is written as pocketd reads it`() {
        val spec = LaunchSpec(
            project = "/Users/me/pocket", checkout = Checkout(worktree = "/Users/me/.worktrees/pocket/fix"), provider = "claude",
            access = Access.ASK, plan = false, prompt = "fix the flaky test", chat = true,
        )
        assertEquals(client("agent_create_chat"), sent("c9", ClientMessage.Create("r9", spec)))
    }

    @Test
    fun `a session's settings are written as pocketd reads them`() {
        assertEquals(client("agent_settings"), sent("p5", ClientMessage.Settings("a1", model = "opus", effort = "high")))
        assertEquals(client("agent_access"), sent("p6", ClientMessage.Settings("a1", access = Access.EDITS)))
        assertEquals(client("agent_settings_options"), sent("p6", ClientMessage.Settings("a1", options = mapOf("fast" to "true"))))
        assertEquals(client("agent_compact"), sent("p3", ClientMessage.Compact("a1")))
    }

    @Test
    fun `an answer carries its option, its words or the picks of each question`() {
        assertEquals(client("permission_resolve_option"), sent("r2", ClientMessage.Resolve("q1", Decision.ALLOW, option = "always")))
        assertEquals(client("permission_resolve_feedback"), sent("r3", ClientMessage.Resolve("q1", Decision.DENY, message = "use b.txt instead")))
        assertEquals(client("permission_resolve_answers"), sent("r3", ClientMessage.Resolve("q1", Decision.ALLOW, answers = mapOf("Which color?" to "Blue"))))
    }

    @Test
    fun `what the composer lists is asked for as pocketd reads it`() {
        assertEquals(client("agent_commands"), sent("p9", ClientMessage.ListCommands("a1")))
        assertEquals(client("skills_list"), sent("s1", ClientMessage.ListSkills("claude", "/Users/me/dev/pocket")))
        assertEquals(client("agent_models"), sent("m1", ClientMessage.ListModels("claude")))
        assertEquals(client("fs_search"), sent("fs", ClientMessage.SearchFiles("/Users/me/dev/pocket", "mainrs", 50)))
        assertEquals(client("attach_put"), sent("ap", ClientMessage.PutAttachment("u1", "shot.png", 0, "iVBORw0KGgo=", last = true)))
    }

    @Test
    fun `an agent's commands and the files a search found are read`() {
        val commands = (server("agent_commands").message as AgentCommands).commands
        assertEquals(listOf("goal", "review"), commands.map { it.name })
        assertEquals("<pr>", commands[1].argumentHint)
        val skills = server("skills_list").message as SkillsList
        assertEquals("claude" to "/Users/me/dev/pocket", skills.provider to skills.project)
        assertEquals("project" to ".agents/skills/fix-root-cause/SKILL.md", skills.commands[0].scope to skills.commands[0].path)
        assertEquals(listOf("src/main.rs", "src/main_test.rs"), (server("fs_search").message as FilesFound).paths)
        assertEquals("/Users/me/.anywhere/attachments/u1.png", (server("attach_done").message as AttachDone).path)
    }

    @Test
    fun `a model's own efforts and settings are read, an empty list of efforts apart from none given`() {
        val models = (server("agent_models_settings").message as AgentModels).models
        assertEquals(listOf("low", "high"), models[0].efforts)
        assertEquals("low", models[0].defaultEffort)
        assertEquals(emptyList<String>(), models[1].efforts)
        assertEquals("openai", models[1].upstream)
        assertEquals("On", models[1].settings?.first()?.picked(mapOf("fast" to "true"))?.name)
        assertEquals("Off", models[1].settings?.first()?.picked(null)?.name)
        assertEquals(null, (server("agent_models").message as AgentModels).models[0].efforts)
    }

    @Test
    fun `a provider says its efforts, whether it ever asks and what its chat can do`() {
        val providers = (server("agent_providers").message as AgentProviders).providers.associateBy { it.id }
        assertEquals(listOf("low", "medium", "high", "xhigh", "max"), providers.getValue("claude").efforts)
        assertEquals(true, providers.getValue("pi").neverAsks)
        assertEquals(ChatCaps(interrupt = true, compact = false, sendWhileWorking = true, subAgents = true), providers.getValue("cursor").chat)
    }

    @Test
    fun `a summary says how full its context is and whether only the chat drives it`() {
        val agent = (server("agent_update_chat_only").message as AgentUpdate).agent
        assertEquals(48_000, agent.tokensUsed)
        assertEquals(1_000_000, agent.contextWindow)
        assertEquals(true, agent.chatOnly)
        assertEquals(mapOf("fast" to "true"), (server("agent_update_options").message as AgentUpdate).agent.options)
    }

    @Test
    fun `a summary carries its goal with what it spent of its budget`() {
        val goal = (server("agent_update_goal").message as AgentUpdate).agent.goal
        assertEquals(Goal("tests pass", "active", tokensUsed = 16510, tokenBudget = 50000), goal)
    }

    @Test
    fun `where a new session runs is written as pocketd reads it`() {
        val local = LaunchSpec("/Users/me/dev/pocket", Checkout(local = "l1"), "claude", Access.EDITS, plan = false, prompt = "review the diff")
        assertEquals(client("agent_create_local"), sent("c1", ClientMessage.Create("r1", local)))
        val named = LaunchSpec("/Users/me/repo", Checkout(new = NewWorktree("fix-the-login", "main", autoName = true)), "claude", Access.ASK, plan = false, prompt = "fix the login")
        assertEquals(client("agent_create_auto_name"), sent("create-r1", ClientMessage.Create("r1", named)))
        assertEquals(client("local_create"), sent("lc", ClientMessage.CreateLocal("l1", "/Users/me/dev/pocket", "Local 2")))
        assertEquals(client("worktree_create_branch"), sent("wc", ClientMessage.CreateWorktree("r3", "/Users/me/dev/pocket", "", branch = "fix-login")))
        assertEquals(client("worktree_create_pr"), sent("wc", ClientMessage.CreateWorktree("r2", "/Users/me/dev/pocket", "", pr = 118)))
        assertEquals(client("branch_list"), sent("bl", ClientMessage.ListBranches("/Users/me/dev/pocket")))
    }

    @Test
    fun `a model's own settings go with a new session`() {
        val spec = LaunchSpec(
            "/Users/me/pocket", Checkout(worktree = "/Users/me/.worktrees/pocket/fix"), "cursor", Access.ASK, plan = false, prompt = "fix the flaky test",
            chat = true, model = "gpt-5.4", options = mapOf("fast" to "true", "reasoning" to "high"),
        )
        assertEquals(client("agent_create_options"), sent("c12", ClientMessage.Create("r12", spec)))
    }

    @Test
    fun `a project's branches, a new worktree and every Local are read`() {
        assertEquals(BranchList(listOf(Branch("main"), Branch("fix-login")), listOf(Branch("origin/main")), current = "main"), server("branch_list").message)
        assertEquals(WorktreeCreated("r1", "/Users/me/.worktrees/pocket/calm-otter", "calm-otter"), server("worktree_created").message)
        assertTrue(server("worktree_progress").message.isInterim)
        assertEquals(LocalList(listOf(Local("l1", "/Users/me/dev/pocket", "Local 2"))), server("local_list").message)
    }

    private val tree = "/Users/me/dev/pocket"

    @Test
    fun `git verbs are written as pocketd reads them`() {
        assertEquals(client("git_status"), sent("gs", ClientMessage.Status(tree, cursor = 500, limit = 500)))
        assertEquals(client("git_watch_stop"), sent("gw", ClientMessage.Watch(emptyList())))
        assertEquals(client("git_diff_base"), sent("gd", ClientMessage.Diff(tree, "src/main.rs", DiffAt.Base())))
        assertEquals(client("git_diff_commit"), sent("gd", ClientMessage.Diff(tree, "src/main.rs", DiffAt.Commit("1b59160"))))
        assertEquals(client("git_commit"), sent("gc", ClientMessage.ReadCommit(tree, "1b59160")))
        assertEquals(client("git_commit_create"), sent("gcc", ClientMessage.Commit(tree, "Fix login", amend = false, all = true)))
        assertEquals(client("git_stage"), sent("gst", ClientMessage.Stage(tree, listOf("src/main.rs", "README.md"), staged = true)))
        assertEquals(client("git_discard"), sent("gdi", ClientMessage.Discard(tree, listOf("src/main.rs"))))
        assertEquals(client("git_push"), sent("gp", ClientMessage.Push(tree, lease = true)))
        assertEquals(client("git_pull"), sent("gpl", ClientMessage.Pull(tree)))
    }

    @Test
    fun `a tree's changes, diffs, history and commits are read`() {
        val status = server("git_status").message as GitStatus
        assertTrue(status.files.isNotEmpty())
        assertTrue((server("git_diff").message as GitDiff).lines.isNotEmpty())
        assertEquals(true, (server("git_diff_binary").message as GitDiff).binary)
        assertTrue((server("git_log").message as GitLog).commits.isNotEmpty())
        assertTrue((server("git_commit").message as CommitDetail).files.isNotEmpty())
        assertTrue((server("git_compare").message as GitCompare).files.isNotEmpty())
        assertTrue(server("git_changed").message is GitChanged)
        assertTrue(server("git_committed").message is GitCommitted)
    }

    @Test
    fun `gh verbs are written as pocketd reads them`() {
        assertEquals(client("gh_status"), sent("hs", ClientMessage.CheckGh(tree)))
        assertEquals(client("gh_pr"), sent("hp", ClientMessage.ReadPr(tree)))
        assertEquals(client("gh_prs"), sent("hps", ClientMessage.ListPrs(tree)))
        assertEquals(client("gh_pr_create"), sent("hc", ClientMessage.CreatePr(tree, "Fix login", "Closes #12", draft = true, base = "main")))
        assertEquals(client("gh_pr_merge"), sent("hm", ClientMessage.MergePr(tree, 118, "squash")))
        assertEquals(client("gh_pr_ready"), sent("hr", ClientMessage.ReadyPr(tree, 118)))
        assertEquals(client("gh_thread_reply"), sent("htr", ClientMessage.ReplyThread(tree, "PRRT_kwDOA1", "Done")))
        assertEquals(client("gh_thread_resolve"), sent("hts", ClientMessage.ResolveThread(tree, "PRRT_kwDOA1", resolved = true)))
    }

    @Test
    fun `file verbs are written as pocketd reads them`() {
        assertEquals(client("fs_list"), sent("fl", ClientMessage.ListDir(tree, "")))
        assertEquals(client("fs_read"), sent("fr", ClientMessage.ReadFile(tree, "src/main.rs", max = 524_288)))
        assertEquals(client("fs_read_embedded"), sent("fr", ClientMessage.ReadFile(tree, "/tmp/sunset.png", agentId = "a1")))
        assertEquals(client("fs_search"), sent("fs", ClientMessage.SearchFiles(tree, "mainrs", limit = 50)))
    }

    @Test
    fun `a PR, its list, gh's state and what changed are read`() {
        val reply = server("gh_pr").message as GhPr
        val pr = reply.pr!!
        assertEquals(118, pr.number)
        assertTrue(pr.runs.isNotEmpty() && pr.threads.isNotEmpty())
        assertEquals(null, (server("gh_pr_none").message as GhPr).pr)
        assertEquals(GhState.SIGNED_OUT, (server("gh_pr_problem").message as GhPr).problem)
        assertEquals(GhState.NO_REMOTE, (server("gh_pr_no_remote").message as GhPr).problem)
        assertEquals(GhState.FAILED, (server("gh_pr_failed").message as GhPr).problem)
        assertEquals(true, (server("gh_pr_stale").message as GhPr).stale)
        assertEquals(Gate.DRAFT, (server("gh_prs").message as GhPrs).items.single().gate)
        assertEquals(GhState.SIGNED_OUT, (server("gh_prs_problem").message as GhPrs).problem)
        assertEquals(GhStatus(GhState.READY, "me"), server("gh_status").message)
        assertEquals(GhStatus(GhState.MISSING), server("gh_status_missing").message)
        assertEquals(119, (server("gh_pr_created").message as GhPrCreated).number)
        assertEquals(GhChanged(tree), server("gh_changed").message)
    }

    @Test
    fun `the PR gh really answers with decodes with every field the card reads`() {
        val pr = (ServerFrame.decode(File("../../pocketd/internal/github/testdata/golden/cli_pr.json").readText()).message as GhPr).pr!!
        assertEquals(Gate.CHECKS_RUNNING, pr.gate)
        assertEquals("Restores a version.\n\n- [x] tests", pr.body)
        assertEquals("bagtoad", pr.author)
        assertEquals(listOf(ClosingIssue(14575, "Restore an artifact version")), pr.closingIssues)
    }

    @Test
    fun `a folder's entries and a file are read`() {
        val list = server("fs_list").message as FsList
        assertEquals(listOf("src", "node_modules", "README.md", "link"), list.entries.map { it.name })
        assertEquals(1_790_000_000_000, list.entries[0].mtime)
        assertEquals(true, list.entries[1].ignored)
        assertEquals("rust", (server("fs_read_text").message as FsRead).language)
        assertEquals("iVBORw0KGgo=", (server("fs_read_image").message as FsRead).data)
        assertEquals(FileKind.TOO_LARGE, (server("fs_read_too_large").message as FsRead).kind)
    }
}
