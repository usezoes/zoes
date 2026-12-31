package app.zoes.stores

import app.zoes.domain.WorktreeName
import app.zoes.stores.NewSessionDraft.Place
import app.zoes.stores.NewSessionDraft.Source
import app.zoes.wire.Access
import app.zoes.wire.AgentModel
import app.zoes.wire.Checkout
import app.zoes.wire.ClientMessage
import app.zoes.wire.LaunchSpec
import app.zoes.wire.ModelSetting
import app.zoes.wire.NewWorktree
import app.zoes.wire.Project
import app.zoes.wire.ProviderInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val PROJECT = "/Users/mingo/dev/zoes"

class NewSessionDraftTest {
    private val worktree = NewSessionDraft(PROJECT)
    private val local = NewSessionDraft(PROJECT, Place.Local)

    private fun NewSessionDraft.planned(prompt: String = "", neverAsks: Boolean = false) = plan(prompt, emptySet(), localId = "local-1f", localName = "Local 2", neverAsks)

    @Test
    fun `an existing worktree or Local starts the agent there, with only the choices made`() {
        val plan = NewSessionDraft(PROJECT, Place.Tree("/w")).planned("  fix it \n")
        assertEquals(LaunchPlan(LaunchSpec(PROJECT, Checkout(worktree = "/w"), "claude", Access.AUTO, plan = false, prompt = "fix it", chat = true)), plan)
        assertEquals(Checkout(local = "review"), NewSessionDraft(PROJECT, Place.InLocal("review")).planned().spec.checkout)
    }

    @Test
    fun `a new Local is made first under the id the agent then starts in`() {
        val plan = local.planned()
        assertEquals(ClientMessage.CreateLocal("local-1f", PROJECT, "Local 2"), plan.local)
        assertEquals(Checkout(local = "local-1f"), plan.spec.checkout)
    }

    @Test
    fun `the first prompt names where its images landed`() {
        val plan = NewSessionDraft("/code/lumen").plan("Fix it", emptySet(), "local-1f", "Local 2", neverAsks = false, images = listOf("/h/a.png"))
        assertEquals("Fix it\n\n# Attached images\n\n- /h/a.png", plan.spec.prompt)
    }

    @Test
    fun `a new worktree off the default base goes in the create, named from the prompt when no name is typed`() {
        val named = worktree.planned("add dark mode")
        assertEquals(true, named.spec.checkout.new?.autoName)
        assertFalse(named.spec.checkout.new?.name.isNullOrEmpty())
        assertNull(named.worktree)
        assertEquals(Checkout(new = NewWorktree("dark-mode")), worktree.copy(name = "dark-mode").planned("x").spec.checkout)
        assertNull(worktree.planned().spec.checkout.new?.autoName)
    }

    @Test
    fun `a worktree from a base, a branch or a pull request is made first, since a phone can't ask the create for one`() {
        assertEquals(ClientMessage.CreateWorktree("", PROJECT, "t", base = "origin/dev"), worktree.copy(base = "origin/dev", name = "t").planned().worktree)
        assertEquals(ClientMessage.CreateWorktree("", PROJECT, "", branch = "fix/login"), worktree.copy(source = Source.Branch("origin/fix/login")).planned().worktree)
        assertEquals(118, worktree.copy(source = Source.PullRequest("https://github.com/o/r/pull/118")).planned().worktree?.pr)
    }

    @Test
    fun `a draft says what stops it`() {
        assertEquals("Pick a project", NewSessionDraft("").problem(emptySet()))
        assertEquals(WorktreeName.problem("main", setOf("main")), worktree.copy(name = "main").problem(setOf("main")))
        assertNotNull(worktree.copy(name = "main").problem(setOf("main")))
        assertEquals("Pick a branch", worktree.copy(source = Source.Branch("")).problem(emptySet()))
        assertNotNull(worktree.copy(source = Source.PullRequest("soon")).problem(emptySet()))
        assertNull(local.copy(name = "main").problem(setOf("main")))
        assertNull(worktree.problem(emptySet()))
    }

    @Test
    fun `an agent that never asks starts with Full whatever was picked, and Start asks first`() {
        for (held in listOf(Access.ASK, Access.EDITS, Access.AUTO)) {
            val draft = worktree.copy(provider = "pi", access = held)
            assertTrue(draft.confirmsStart(neverAsks = true))
            assertEquals(Access.FULL, draft.planned(neverAsks = true).spec.access)
        }
        assertFalse(worktree.confirmsStart(neverAsks = false))
        assertFalse("Full picked on purpose was confirmed then", worktree.copy(access = Access.FULL).confirmsStart(neverAsks = true))
    }

    @Test
    fun `another agent drops the model and effort picked for the last, and keeps the access`() {
        val draft = worktree.copy(model = "opus", effort = "max", options = mapOf("fast" to "true"), access = Access.ASK).pickingAgent("codex")
        assertEquals(worktree.copy(provider = "codex", access = Access.ASK), draft)
    }

    @Test
    fun `another project starts a fresh worktree`() {
        val draft = NewSessionDraft("/a", Place.Tree("/a/w"), Source.Branch("fix"), base = "dev", name = "mine")
        assertEquals(NewSessionDraft("/b"), draft.picking("/b"))
        assertEquals(draft, draft.picking("/a"))
        assertEquals(Place.Local, local.picking("/b").place)
    }

    @Test
    fun `another machine keeps the project's name and nothing that names a place on the old one`() {
        val there = listOf(Project("/srv/api", "api", emptyList()), Project("/srv/zoes", "zoes", emptyList()))
        val draft = NewSessionDraft(PROJECT, Place.Tree("/w"), base = "origin/dev", name = "t")
        assertEquals(NewSessionDraft("/srv/zoes"), draft.moved("zoes", there))
        assertEquals("/srv/api", draft.moved("gone", there).project)
        assertEquals("", draft.moved("gone", emptyList()).project)
    }

    @Test
    fun `a model, effort or setting the machine's agent doesn't take goes back to its default`() {
        val fast = ModelSetting("fast", "Fast", "false", listOf(ModelSetting.Choice("false", "Off"), ModelSetting.Choice("true", "On")))
        val listed = listOf(AgentModel("sol", efforts = listOf("low", "ultra"), settings = listOf(fast)), AgentModel("luna", efforts = listOf("low")))
        val draft = worktree.copy(model = "sol", effort = "ultra", options = mapOf("fast" to "true"))
        assertEquals(draft, draft.supported(null, listed))
        assertEquals(mapOf("fast" to "true"), draft.planned().spec.options)
        assertEquals(worktree.copy(model = "luna"), draft.copy(model = "luna").supported(null, listed))
        assertEquals(worktree, worktree.copy(model = "opus").supported(null, listed))
        val claude = ProviderInfo("claude", available = true, efforts = listOf("low", "high"))
        assertEquals(worktree.copy(model = "opus"), worktree.copy(model = "opus", effort = "max").supported(claude, emptyList()))
    }

    @Test
    fun `setting a failed start up again goes on in the worktree or Local it made`() {
        val failed = Launch(local.planned(), requestId = "r")
        assertEquals(worktree, worktree.resumed(failed))
        assertEquals(Place.InLocal("local-1f"), local.resumed(failed.copy(madeLocal = true)).place)
        assertEquals(Place.Tree("/a/w"), worktree.resumed(failed.copy(madeTree = "/a/w")).place)
    }

    @Test
    fun `a prompt over what the machine takes is known before anything is made`() {
        fun plan(prompt: String) = worktree.plan(prompt, emptySet(), "l", "Local", neverAsks = false)
        assertEquals(false, plan("a".repeat(64 * 1024)).tooLong)
        assertEquals(true, plan("é".repeat(32 * 1024) + "a").tooLong)
    }
}
