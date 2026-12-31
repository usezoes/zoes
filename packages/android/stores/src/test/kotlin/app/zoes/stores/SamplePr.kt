package app.zoes.stores

import app.zoes.wire.CheckRun
import app.zoes.wire.Checks
import app.zoes.wire.Gate
import app.zoes.wire.PullRequest
import app.zoes.wire.ReviewThread
import app.zoes.wire.ThreadComment

internal fun thread(
    id: String,
    path: String = "src/a.rs",
    resolved: Boolean = false,
    outdated: Boolean = false,
    authors: List<String> = listOf("mira", "bo"),
) = ReviewThread(
    id = id, path = path, line = 42, outdated = outdated, resolved = resolved,
    comments = authors.map { ThreadComment(it, "said", 0, "@@ -1,4 +1,4 @@\n a\n b\n-c\n+d\n e") },
)

internal fun samplePr(
    gate: String = Gate.CHECKS_FAILED,
    head: String = "aaa",
    title: String = "t",
    threads: List<ReviewThread> = listOf(thread("1", authors = listOf("mira")), thread("2", authors = listOf("mira")), thread("3", resolved = true)),
) = PullRequest(
    number = 12, title = title, url = "https://github.com/acme/app/pull/12", state = "OPEN", draft = false, base = "main", head = head,
    checks = Checks(passed = 1, failed = 1, pending = 0), runs = listOf(CheckRun("test", "failed"), CheckRun("build", "passed")),
    reviews = emptyList(), requested = emptyList(), mergeable = "MERGEABLE", gate = gate, threads = threads,
)
