package launch

import (
	"slices"
	"strings"
	"testing"

	"pocketd/internal/providers"
)

func TestAnAsideOfCodexHasNoToolsOfTheUsersAndAShellOnlyToRead(t *testing.T) {
	bare := strings.Join(AsideArgv(providers.Codex.ID, "codex", Aside{}), " ")
	reads := strings.Join(AsideArgv(providers.Codex.ID, "codex", Aside{Reads: true}), " ")
	for _, argv := range []string{bare, reads} {
		if !strings.Contains(argv, "--ignore-user-config") || !strings.Contains(argv, "-s read-only") || !strings.HasSuffix(argv, " -") {
			t.Error(argv)
		}
	}
	if !strings.Contains(bare, "features.shell_tool=false") || strings.Contains(reads, "features.shell_tool=false") {
		t.Errorf("%s\n%s", bare, reads)
	}
}

func TestAnAsideOfClaudeHasNoToolsOrOnlyThoseThatRead(t *testing.T) {
	reads := strings.Join(AsideArgv(providers.Claude.ID, "claude", Aside{Reads: true}), " ")
	if !strings.Contains(reads, "--permission-mode dontAsk --tools Read,Grep,Glob,Bash --allowedTools "+strings.Join(lookups, " ")) || !strings.Contains(reads, "--setting-sources  ") {
		t.Error(reads)
	}
	if argv := AsideArgv(providers.Claude.ID, "claude", Aside{}); !slices.Equal(argv[len(argv)-2:], []string{"--tools", ""}) {
		t.Errorf("%q", argv)
	}
}
