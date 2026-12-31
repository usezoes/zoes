# One login belongs to one account

Two accounts signed in as the same person share one limit, so the second adds nothing to switch to. Adding such an account is already refused. Signing an existing account in again is not: work can come back as home, and both stay listed. After this, that sign-in is refused too.

Status: built with #1127.

## Today

| How the duplicate comes about | What happens |
|---|---|
| Add an account with a login already listed | Refused: "… is already added". Signed out, folder deleted |
| Sign an added account in again with another account's login | **Kept** as a duplicate. `Store.Finish` takes the new identity without checking it |
| Sign the built-in login in as an added account | Kept as a duplicate |
| `/login` inside a session | Kept as a duplicate. Zoes doesn't see the sign-in end |

A duplicate carries `Same`. The desktop hides it unless it is the default or has a session, and `Best` never switches to it.

## The rule

An added account can't take a login that another account holds.

1. **Same login** means the same email, ignoring case, and the same organization: `organizationUuid` for Claude Code, `chatgpt_account_id` for Codex. Antigravity has only the email. One email in two organizations is two logins, with two limits. When either organization isn't known, the email decides.
2. **Signing in again with its own login** always works, also when that login is already a duplicate.
3. **Signing in again with another account's login** is refused. Zoes signs that account's folder out, and keeps the account, its name and its history. Its row says why until the next sign-in:
   - the holder is signed in: "{email} is already added";
   - the holder is signed out: "{email} belongs to {name}. Sign in there instead."
4. **The built-in login is never refused or signed out.** The terminal uses it too. The added account becomes the duplicate, as today.
5. **Duplicates already on a machine stay** as they are: tagged, hidden when unused, skipped when switching. An upgrade signs nobody out.

## Where it goes

- `accounts.go`
  - `entry` gains the organization, so a signed-out account can still be compared. Entries without one fall back to rule 1's last sentence.
  - One function answers who holds a login. `Finish` uses it for both a new account and one signing in again; `list` uses the same comparison for `Same`.
  - `Finish` keeps the stored email and plan when it refuses, and calls `signOut` outside the lock, as it does for a new account.
  - The refusal is kept in memory and sent as `Account.Error`. A restart leaves the row signed out.
- `claude.go`, `codex.go`: `identity` also returns the organization.
- `pocket/src/accounts.rs`: `subline` already prints `error`. Check that the row reads well when signed out, and add the texts to `i18n` (Simplified Chinese, Korean).
- `packages/web/src/pages/docs/accounts.astro`: one sentence on the rule.

## To settle first

- **Sessions running on the account.** The sign-in has already replaced their login by the time Zoes sees it, and signing out would stop them. Proposed: refuse to start the sign-in while sessions run there, as Remove does. The cost is that an expired login with a session open needs that session stopped first.

## Not here

- Catching `/login` inside a session.
- Merging or removing duplicates that already exist.

## Done when

- An added account signed in again as another account ends signed out, keeps its name and email, and shows the reason. The other account stays signed in.
- The same for a login the built-in account holds.
- An account signed in again as itself stays, including one that was already a duplicate.
- `A@x.com` and `a@x.com` are one login. The same email in two organizations is two, both can be added, and switching can move between them.
- Signing the built-in login in as an added account signs nobody out.
- An `accounts.json` from before loads, and its duplicates are listed as they were.
- A signed-out account still holds its login: another can't take it.
