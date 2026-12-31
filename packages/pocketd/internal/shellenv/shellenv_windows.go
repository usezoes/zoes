package shellenv

import (
	"cmp"
	"context"
	"os"
	"os/exec"
	"path/filepath"
	"slices"
	"strings"
	"time"

	"golang.org/x/sys/windows/registry"
)

// LoginShell is PowerShell 7 when installed, else the Windows PowerShell every Windows has.
func LoginShell() string {
	if p, err := exec.LookPath("pwsh.exe"); err == nil {
		return p
	}
	return filepath.Join(cmp.Or(os.Getenv("SystemRoot"), `C:\Windows`), "System32", "WindowsPowerShell", "v1.0", "powershell.exe")
}

// Base is pocketd's own env: Task Scheduler starts it with the account's
// full env, which is what a new terminal window gets too.
func Base(environ []string, shell string) []string {
	out := slices.DeleteFunc(slices.Clone(environ), func(kv string) bool {
		k, _, _ := strings.Cut(kv, "=")
		return dropped[k] || slices.ContainsFunc([]string{"SHELL", "COLORTERM", "TERM_PROGRAM"}, func(d string) bool { return strings.EqualFold(k, d) })
	})
	return append(out,
		"SHELL="+shell,
		"COLORTERM=truecolor",
		// Lets Claude Code open links on click: mouse reports can't carry ⌘.
		"TERM_PROGRAM=ghostty",
	)
}

// Capture only adds to env's PATH: PowerShell profiles rarely touch it, and
// running one costs seconds. Windows gives a running process no new PATH, so
// what was installed since pocketd started is read from the registry.
func Capture(ctx context.Context, shell string, env []string, limit time.Duration) Result {
	return Result{Env: WithFolders(env, installedFolders()), Mode: "base"}
}

// installedFolders is the PATH a new terminal would get, and where Claude
// Code's installer puts claude, which it doesn't always add to PATH.
func installedFolders() []string {
	var folders []string
	for _, at := range []struct {
		root registry.Key
		key  string
	}{
		{registry.LOCAL_MACHINE, `SYSTEM\CurrentControlSet\Control\Session Manager\Environment`},
		{registry.CURRENT_USER, "Environment"},
	} {
		folders = append(folders, registryPath(at.root, at.key)...)
	}
	if home, err := os.UserHomeDir(); err == nil {
		bin := filepath.Join(home, ".local", "bin")
		if st, err := os.Stat(bin); err == nil && st.IsDir() {
			folders = append(folders, bin)
		}
	}
	return folders
}

func registryPath(root registry.Key, key string) []string {
	k, err := registry.OpenKey(root, key, registry.QUERY_VALUE)
	if err != nil {
		return nil
	}
	defer k.Close()
	v, kind, err := k.GetStringValue("Path")
	if err != nil {
		return nil
	}
	if kind == registry.EXPAND_SZ {
		if expanded, err := registry.ExpandString(v); err == nil {
			v = expanded
		}
	}
	return strings.Split(v, ";")
}

// runnable goes by extension, as Windows has no execute bit: Mode never sets 0o111 there.
func runnable(path string, _ os.FileInfo) bool {
	ext := filepath.Ext(path)
	for _, e := range strings.Split(cmp.Or(os.Getenv("PATHEXT"), ".COM;.EXE;.BAT;.CMD"), ";") {
		if e != "" && strings.EqualFold(e, ext) {
			return true
		}
	}
	return false
}
