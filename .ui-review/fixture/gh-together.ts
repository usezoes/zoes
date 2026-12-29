// What GitHub answers the desktop's query for the PRs of several branches (git::github::together), from the files the `gh` stub's `pr view` prints.
// Usage: gh-together.ts <dir of files> <gh's arguments …>
import { existsSync, readFileSync } from "node:fs";
import { join } from "node:path";

const [dir, ...args] = process.argv.slice(2) as [string, ...string[]];
const nodes = (list: unknown[] = []) => ({ pageInfo: { hasNextPage: false }, nodes: list });
type Check = { workflowName?: string };
const repository: Record<string, unknown> = {};
for (const arg of args) {
  const [, i, branch] = /^b(\d+)=(.*)$/s.exec(arg) ?? [];
  if (!branch) continue;
  const file = join(dir, `${branch.replace("/", "-")}.json`);
  const pr = existsSync(file) && JSON.parse(readFileSync(file, "utf8"));
  const checks = (pr?.statusCheckRollup ?? []).map((c: Check) => ({ ...c, checkSuite: { workflowRun: { workflow: { name: c.workflowName ?? "" } } } }));
  const node = pr && {
    ...pr,
    isCrossRepository: false,
    labels: nodes(pr.labels),
    latestReviews: nodes(pr.latestReviews),
    reviewRequests: nodes(pr.reviewRequests?.map((requestedReviewer: unknown) => ({ requestedReviewer }))),
    comments: nodes(pr.comments),
    reviews: nodes(pr.reviews),
    commits: nodes(pr.commits?.map((c: { authors?: { login: string; name: string }[] }) => ({ commit: { ...c, authors: { nodes: c.authors?.map((a) => ({ name: a.name, user: { login: a.login } })) } } }))),
    head: { nodes: [{ commit: { statusCheckRollup: { contexts: nodes(checks) } } }] },
    reviewThreads: nodes(),
  };
  repository[`b${i}`] = { nodes: node ? [node] : [] };
  repository[`o${i}`] = { nodes: pr?.state === "OPEN" ? [{ number: pr.number }] : [] };
}
console.log(JSON.stringify({ data: { repository } }));
