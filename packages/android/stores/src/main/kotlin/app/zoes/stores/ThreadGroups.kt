package app.zoes.stores

import app.zoes.markdown.MdBlock
import app.zoes.markdown.MdInline
import app.zoes.markdown.parseMarkdown
import app.zoes.wire.CheckRun
import app.zoes.wire.PullRequest
import app.zoes.wire.ReviewThread

/** How far a review thread has got (`Thread::state` in github.rs). `SENT`: its agent still works on it. */
enum class ThreadState {
    OPEN, SENT, REPLIED, RESOLVED;

    companion object {
        fun of(t: ReviewThread, sent: Boolean = false): ThreadState = when {
            t.resolved -> RESOLVED
            sent -> SENT
            t.comments.firstOrNull()?.author != t.comments.lastOrNull()?.author -> REPLIED
            else -> OPEN
        }
    }
}

/** Which threads the Comments screen lists: `resolved` ones too, and `outdated` ones, whose line the PR has since changed. */
data class ThreadFilter(val resolved: Boolean = false, val outdated: Boolean = true) {
    fun shows(t: ReviewThread) = (resolved || !t.resolved) && (outdated || !t.outdated)
}

/** A file's threads, in the order the PR lists them. */
data class ThreadGroup(val path: String, val threads: List<ReviewThread>)

/** Why the Comments screen lists nothing. */
sealed interface NoThreads {
    data object NoComments : NoThreads

    /** Threads the filter hides only for being outdated; Show turns outdated back on. */
    data class OutdatedHidden(val count: Int) : NoThreads

    data object AllResolved : NoThreads
}

object ThreadGroups {
    /** The threads `filter` shows, grouped by file in order of each file's first thread. */
    fun group(threads: List<ReviewThread>, filter: ThreadFilter): List<ThreadGroup> =
        threads.filter(filter::shows).groupBy { it.path }.map { ThreadGroup(it.key, it.value) }

    fun unresolved(threads: List<ReviewThread>) = threads.count { !it.resolved }

    /** What the agent could still be sent: failed checks and open threads it isn't `fixing` (`to_fix`). */
    fun unsent(pr: PullRequest, fixing: SentFixes?): Pair<List<CheckRun>, List<ReviewThread>> {
        val checks = pr.runs.filter { it.outcome == "failed" && it.name !in fixing?.checks.orEmpty() }
        val threads = pr.threads.filter { ThreadState.of(it, it.id in fixing?.threads.orEmpty()) == ThreadState.OPEN }
        return checks to threads
    }

    /** Why `filter` shows none of `threads`, or null when it shows some. */
    fun empty(threads: List<ReviewThread>, filter: ThreadFilter): NoThreads? {
        if (threads.any(filter::shows)) return null
        if (threads.isEmpty()) return NoThreads.NoComments
        val hidden = threads.count { it.outdated && (filter.resolved || !it.resolved) }
        return if (hidden > 0) NoThreads.OutdatedHidden(hidden) else NoThreads.AllResolved
    }

    /** A comment as plain words, for a card folded to a couple of lines. */
    fun preview(body: String): String = words(parseMarkdown(body))

    private fun words(blocks: List<MdBlock>): String = blocks.joinToString(" ") { block ->
        when (block) {
            is MdBlock.Paragraph -> plain(block.content)
            is MdBlock.Heading -> plain(block.content)
            is MdBlock.ItemList -> block.items.joinToString(" ") { words(it.blocks) }
            is MdBlock.Quote -> words(block.blocks)
            is MdBlock.Alert -> words(block.body)
            is MdBlock.Code -> block.code.trim()
            is MdBlock.Table -> block.header.joinToString(" ", transform = ::plain)
            MdBlock.Rule -> ""
        }
    }

    private fun plain(inlines: List<MdInline>): String = inlines.joinToString("") { inline ->
        when (inline) {
            is MdInline.Text -> inline.text
            is MdInline.Code -> inline.code
            is MdInline.Path -> inline.path
            is MdInline.Emphasis -> plain(inline.content)
            is MdInline.Strong -> plain(inline.content)
            is MdInline.Strikethrough -> plain(inline.content)
            is MdInline.Link -> plain(inline.content)
            is MdInline.Image -> inline.alt
            MdInline.SoftBreak, MdInline.HardBreak -> " "
        }
    }

    /** The reply box's prompt: whom the reply answers. */
    fun replyPrompt(t: ReviewThread) = "Reply to ${t.comments.firstOrNull()?.author.orEmpty()}…"
}
