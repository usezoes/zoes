#!/usr/bin/env bash
# Checks model/SessionHandoff.tla: the promise, each known finding, each broken variant.
# Usage: check.sh [case ...]    With no case, every case runs.
#        check.sh --accept      Every case, then record the covered code as what the model describes.
# Exit: 0 as expected, 1 a case differs (whatever else changed), 2 it could not run, 3 session code the model doesn't describe yet.
set -uo pipefail
export LC_ALL=C

TLC_VERSION=1.7.4
TLC_SHA256=936a262061c914694dfd669a543be24573c45d5aa0ff20a8b96b23d01e050e88
here=$(cd "$(dirname "$0")/.." && pwd)
cache=${XDG_CACHE_HOME:-$HOME/.cache}/zoes-tla
jar=$cache/tla2tools-$TLC_VERSION.jar

# name | expected | restarts | Hooks | Allow | Mutant
cases='promise|pass|2|TRUE, FALSE||none
noPromptYet|FollowsClaude|1|TRUE, FALSE|noPromptYet|none
clearDuringHandoff|FollowsClaude|1|TRUE, FALSE|clearDuringHandoff|none
restartAgain|ShownOnce|2|TRUE, FALSE|restartAgain|none
failedStart|ShowsEverything|2|TRUE, FALSE|failedStart|none
noConversationYet|KeepsItsId|1|TRUE, FALSE|noConversationYet|none
messageBeatsAttach|ShowsEverything|1|TRUE, FALSE|messageBeatsAttach|none
hookOvertakesInit|FollowsClaude|1|TRUE, FALSE|hookOvertakesInit|none
mutant-issue1150|NeverWiped|1|TRUE||issue1150
mutant-hookedAlways|FollowsClaude|1|FALSE||hookedAlways
mutant-readIgnored|ShowsEverything|1|TRUE, FALSE||readIgnored
mutant-noFlush|ShowsEverything|1|TRUE, FALSE||noFlush'

accept=0
if [ "${1:-}" = --accept ]; then accept=1; shift; fi

die() { echo "check.sh: $*" >&2; exit 2; }
command -v java >/dev/null && java -version >/dev/null 2>&1 || die "needs Java 11 or later on PATH"
[ $accept = 0 ] || [ $# = 0 ] || die "--accept takes no case: it needs every one"
sha() { if command -v sha256sum >/dev/null; then sha256sum; else shasum -a 256; fi | cut -d' ' -f1; }
if [ ! -f "$jar" ]; then
  mkdir -p "$cache"
  curl -fsSL --retry 3 -o "$jar.part" "https://github.com/tlaplus/tlaplus/releases/download/v$TLC_VERSION/tla2tools.jar" || die "can't download TLC $TLC_VERSION"
  mv "$jar.part" "$jar"
fi
[ "$(sha < "$jar")" = "$TLC_SHA256" ] || die "$jar isn't TLC $TLC_VERSION: its checksum differs"

pocketd=$(git -C "$here" rev-parse --show-toplevel)/packages/pocketd
covered=$here/model/covered.txt
names() { sed -n "/^## $1/,/^## $2/p" "$here/SKILL.md" | grep -oE '`[A-Za-z0-9_/]+\.go(:[A-Za-z0-9_]+)?`' | tr -d '`' | sort -u; }
handoff_steps() {
  awk '/^\tif ctx[.]Err[(][)] != nil/ { stopping = 1 }
    stopping || /(handedDown|statedb[.]Open|openOrchestrator|restoring|Reattach|Restore|closeAbsent|Watch|Freeze|Carry|Release|handover|handoff[.]Write)[(]/'
}
# Prints file.go, or the function or type file.go:name, without its comment lines. serve changes too often to
# compare whole, so only its handoff steps and its shutdown count.
code() {
  awk -v f="${1#*.go}" 'BEGIN { sub(/^:/, "", f); on = all = f == "" }
    !on && $0 ~ "^(func ([(][^)]*[)] )?|type )" f "[^A-Za-z0-9_]" { on = 1 }
    on && !/^[ \t]*\/\// { print } !all && on && (/^}/ || /^func.*}$/) { on = 0 }' |
    if [ "${1#*:}" = serve ]; then handoff_steps; else cat; fi
}
now() { code "$1" 2>/dev/null < "$pocketd/${1%:*}"; }
recorded=$(cat "$covered" 2>/dev/null)
current=$(
  names Coverage 'Outside the model' | while read -r name; do
    body=$(now "$name"); if [ -n "$body" ]; then echo "$(sha <<<"$body")  $name"; else echo "gone  $name"; fi
  done
  names 'Outside the model' Scope | sed 's/^/outside  /'
)
[ -n "$current" ] || die "SKILL.md lists no covered code"

stale=0
base=$(git -C "$pocketd" log -1 --format=%H -- "$covered")
for name in $(diff <(echo "$recorded") <(echo "$current") | sed -n 's/^[<>] .*  //p' | sort -u); do
  stale=1; echo "CHANGED    $name"
  # A listed file already shows the diff of its functions.
  [ "$name" = "${name%:*}" ] || ! grep -q "  ${name%:*}\$" <<<"$current" || continue
  # A shallow clone may not hold the version that was recorded.
  was=$(git -C "$pocketd" show "$base:./${name%:*}" 2>/dev/null | code "$name")
  grep -qxF "$(sha <<<"$was")  $name" <<<"$recorded" || continue
  diff <(echo "$was") <(now "$name") | sed 's/^/    /'
done

session_writes='[.](transcript|hooked)(, [a-zA-Z.]+)* [+]?= |[{ \t](transcript|hooked): |[.]conversation(, [a-zA-Z.]+)* [+]?= |tailed[.](Store|Add|Swap|CompareAndSwap)[(]|[.](SetConversation|ClearTimeline|CutTimeline|SetRestorable|CloseAbsent)[(]|Timeline[.](Clear|Cut)[(]|handoff[.](Write|Read)[(]|Remove(All)?[(]handoff|(DELETE FROM|INTO|UPDATE( OR [A-Z]+)?) (items|sessions)([^a-z_]|$)'
unlisted=$(cd "$pocketd" && find cmd internal -name '*.go' ! -name '*_test.go' -exec awk -v writes="$session_writes" '
  /^func / { f = $0; sub(/^func ([(][^)]*[)] )?/, "", f); sub(/[^A-Za-z0-9_].*/, "", f) }
  !/^[ \t]*\/\// && $0 ~ writes { print FILENAME ":" f }' {} + | sort -u | while read -r name; do
    grep -qE "  (${name%:*}|$name)\$" <<<"$current" || echo "$name"
  done)
if [ -n "$unlisted" ]; then stale=1; sed 's/^/UNLISTED   /' <<<"$unlisted"; fi
[ $stale = 0 ] || echo "The model may not describe the code above: see \"When covered code changed\" in SKILL.md."

out=$(mktemp -d "${TMPDIR:-/tmp}/session-handoff.XXXXXX")

run() {
  # One worker finds the same shortest counterexample every time.
  local name=$1 restarts=$3 hooks=$4 allow=$5 mutant=$6 dir=$out/$1 workers=1
  [ -z "$allow" ] || allow="\"$allow\""
  [ "$2" != pass ] || workers=4
  mkdir -p "$dir/tmp" && cp "$here/model/SessionHandoff.tla" "$dir/" && cd "$dir" || return
  cat > SessionHandoff.cfg <<CFG
SPECIFICATION Spec
CONSTANTS
  MaxLines = 2
  MaxRestarts = $restarts
  Hooks = {$hooks}
  Allow = {$allow}
  Mutant = "$mutant"
INVARIANTS
  KeepsItsId
  NeverWiped
  ShownOnce
  FollowsClaude
  ShowsEverything
CFG
  # TLC unpacks its own modules into the temp dir and deletes them, so runs side by side can't share one.
  java -Djava.io.tmpdir="$dir/tmp" -XX:+UseParallelGC -Xmx2g -jar "$jar" -deadlock -workers $workers -metadir "$dir/states" SessionHandoff > tlc.out 2>&1
  rm -rf "$dir/states" "$dir/tmp"
}

trace() {
  awk '/^State [0-9]+:/ { n = $2; sub(/^</, "", $3); sub(/>$/, "", $3); act = $3; if (n + 0 > 1) printf "\n    %d. %s ", n - 1, act; next }
    /^\/\\ / { k = $2; v = $0; sub(/^\/\\ [a-zA-Z]+ = /, "", v)
      if (n + 0 > 1 && was[k] != v && k !~ /^(heard|tailed|held)$/) printf " %s=%s", k, v
      if (n + 0 == 1 && k ~ /^(chat|hooks)$/) printf "    %s=%s", k, v
      was[k] = v } END { print "" }' "$1"
}

picked=$cases
[ $# -eq 0 ] || picked=$(for want in "$@"; do grep "^$want|" <<<"$cases" || die "no case $want"; done) || exit 2
while IFS='|' read -r name rest; do
  while [ "$(jobs -rp | wc -l)" -ge 4 ]; do sleep 0.1; done
  ( IFS='|' read -r expected restarts hooks allow mutant <<<"$rest"; run "$name" "$expected" "$restarts" "$hooks" "$allow" "$mutant" ) &
done <<<"$picked"
wait

bad=0
while IFS='|' read -r name expected _; do
  log=$out/$name/tlc.out
  if grep -q 'No error has been found' "$log"; then got=pass
  else got=$(sed -n 's/^Error: Invariant \([A-Za-z]*\) is violated.*/\1/p' "$log"); got=${got:-"TLC error"}; fi
  if [ "$got" = "$expected" ]; then mark=ok; else mark=UNEXPECTED; bad=1; fi
  printf '%-10s %-20s expected %-16s got %-16s %s\n' "$mark" "$name" "$expected" "$got" "$(grep -o '[0-9]* distinct states' "$log" | tail -1)"
  if [ "$mark" = UNEXPECTED ] || { [ $# -gt 0 ] && [ "$got" != pass ]; }; then
    if [ "$got" = "TLC error" ]; then tail -15 "$log"; else trace "$log"; fi
  fi
done <<<"$picked"
echo "TLC output: $out"
[ $bad = 0 ] || exit 1
if [ $accept = 1 ]; then
  [ -z "$unlisted" ] || die "list the UNLISTED code in SKILL.md first"
  ! grep '^gone' <<<"$current" || die "SKILL.md covers code that is gone"
  echo "$current" > "$covered" || die "can't write $covered"
  echo "Recorded $covered"; exit 0
fi
[ $stale = 0 ] || exit 3
