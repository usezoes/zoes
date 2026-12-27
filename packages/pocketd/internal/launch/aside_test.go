package launch

import (
	"slices"
	"strings"
	"testing"

	"pocketd/internal/providers"
)

func TestAnAsideOfCodexHasNoToolsOfTheUsersAndAShellOnlyToRead(t *testing.T) {
	bare := strings.Join(asideArgv(providers.Codex.ID, "codex", Aside{}), " ")
	reads := strings.Join(asideArgv(providers.Codex.ID, "codex", Aside{Reads: true}), " ")
	for _, argv := range []string{bare, reads} {
		if !strings.Contains(argv, "--ignore-user-config") || !strings.Contains(argv, "-s read-only") || !strings.HasSuffix(argv, " -") {
			t.Error(argv)
		}
	}
	if !strings.Contains(bare, "features.shell_tool=false") || strings.Contains(reads, "features.shell_tool=false") {
		t.Errorf("%s\n%s", bare, reads)
	}
}

func TestAnAsideOfClaudeHasNoToolsUnlessItReads(t *testing.T) {
	if argv := asideArgv(providers.Claude.ID, "claude", Aside{}); !slices.Equal(argv[len(argv)-2:], []string{"--tools", ""}) {
		t.Errorf("%q", argv)
	}
}
