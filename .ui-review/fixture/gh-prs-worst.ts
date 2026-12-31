// FIXTURE_GH_PRS=worst: the longest, shortest, emptiest and most of everything GitHub allows on a pull request.
import type { Check, Pr } from "./gh-prs";

const LONG_REPO = "northwind-industries-holdings/warehouse-inventory-synchronisation-service-and-shelf-label-printer";
const LONG_LOGIN = "aleksandra-wisniewska-kowalczyk_nwind";
const times = <T>(n: number, of: (i: number) => T) => Array.from({ length: n }, (_, i) => of(i));

const checks: Check[] = [
  ["integration / warehouse-inventory-synchronisation-service (ubuntu-24.04-arm, node 22, postgres 17, shard 3 of 12)", "FAILURE"],
  ["lint", "FAILURE"], ["codeql / analyze (javascript-typescript)", "FAILURE"], ["deploy-preview", "RUNNING"],
  ...times(34, (i): Check => [`unit / shard ${i + 1} of 34`, "SUCCESS"]), ...times(6, (i): Check => [`nightly ${i + 1}`, "SKIPPED"]),
];

const body = `Retries a sync that the warehouse dropped halfway. See https://example.com/workspaces/northwind/projects/q3-launch/docs/9f8e7d6c5b4a?tab=comments&filter=unresolved&highlight=warehouse-inventory-synchronisation.

| Shelf | Before | After | Note |
| --- | ---: | ---: | --- |
| A-1 | 12,345,678 | 0 | a cell with a good deal more to say than the others, which must wrap or scroll |
| B-2 | 1 | 1 | |

\`\`\`sh
pnpm --filter @northwind/warehouse-inventory-synchronisation-service run test:integration -- --shard=3/12 --reporter=verbose --bail=1 --retries=2
\`\`\`

1. First
   - a list in a list
     - and one in that
2. Second

> A quote that goes on for a while, as quotes in pull requests do when somebody pastes in what the customer wrote to support last week.

${"The warehouse closes the socket after 30 seconds, and the shelf it stopped at is lost with it. ".repeat(12)}`;

const mine = (number: number, title: string, more: Partial<Pr> = {}): Pr => ({
  repo: "a/b", number, title, author: "sam_s", branch: "b", ago: number, add: 1, del: 0, checks: [["test", "SUCCESS"]], body: "", sees: ["sam_s"], ...more,
});
const theirs = (number: number, title: string, more: Partial<Pr> = {}) =>
  mine(number, title, { author: "j_", asked: ["sam_s"], review: "REVIEW_REQUIRED", blocked: true, ...more });

export const worst: Pr[] = [
  mine(1, "fix(warehouse)!: retry_a_sync_that_the_warehouse_dropped_halfway_without_counting_every_shelf_from_the_start_again and then say which shelf it stopped at, so that nobody on the night shift has to walk back to the first aisle and count all of them by hand", {
    repo: LONG_REPO, branch: "feature/REG-104233/retry-a-sync-that-the-warehouse-dropped-halfway-v2-final-revised-after-review", ago: 0, add: 128412, del: 97003,
    labels: ["bug", "customer-feedback-from-enterprise-onboarding-calls", "q3", "urgent", "needs-review", "backend", "frontend", "a11y", "p0", "regression", "docs", "design"],
    asked: times(8, (i) => (i ? `reviewer-${i}_nwind` : LONG_LOGIN)), review: "CHANGES_REQUESTED", mergeable: "CONFLICTING", blocked: true, checks, body,
    threads: times(14, (i) => ({
      id: `W${i}`, path: "services/warehouse-inventory-synchronisation/src/adapters/persistence/postgres/ShelfRepository.integration.test.ts", line: 1200 + i, resolved: i > 11,
      hunk: `@@ -${1200 + i},1 +${1200 + i},2 @@\n+    const shelvesStillToBeCounted = await repository.findShelvesStillToBeCounted({ warehouse, since, limit: 500 });`,
      comments: times(i % 3 ? 1 : 5, (c) => ({ id: `W${i}C${c}`, author: c % 2 ? "sam_s" : LONG_LOGIN, body: c ? "Fair." : "What happens when `since` is in the future?", ago: 30 - i })),
    })),
    notes: times(6, (i) => ({ id: `WN${i}`, author: i % 2 ? "j_" : LONG_LOGIN, body: i ? "+1" : body, ago: 26280 - i })),
  }),
  theirs(2, "修复仓库在同步中途断开后重试的问题，并说明它停在哪个货架上，这样夜班就不必从第一条过道重新开始清点所有货架了"),
  theirs(3, "Đặng Thị Ngọc Hân sửa lỗi đồng bộ kho bị ngắt giữa chừng 👩🏽‍💻", { author: LONG_LOGIN, checks: [["lint", "FAILURE"], ["test", "FAILURE"]] }),
  theirs(4, "إصلاح المزامنة التي توقفت في منتصف الطريق", { ago: 26280 }),
  mine(5, "x", { add: 0 }),
  mine(6, "<script>alert(1)</script> &amp; **bold** `code`", { checks: [], ago: 300 }),
  mine(7, "fix: Benachrichtigungseinstellungenaktualisierungsverfahren", { mergeable: "CONFLICTING", base: "release/2026-10-enterprise-long-term-support", ago: 700 }),
  ...times(60, (i) => mine(100 + i, `Change ${i + 1}`, { review: i % 2 ? "APPROVED" : "REVIEW_REQUIRED", blocked: !(i % 2), ago: 800 + i })),
];
