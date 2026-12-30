package skills

import (
	"cmp"
	"os"
	"path/filepath"
)

// agy reads its own two folders before the project's: https://antigravity.google/docs/customization-discovery/
var antigravity = Harness{SkillName: func(dir, name string) string { return cmp.Or(name, filepath.Base(dir)) }, Roots: func(_, home, cwd string) []Root {
	gemini := filepath.Join(home, ".gemini")
	roots := []Root{
		{Dir: filepath.Join(gemini, "antigravity-cli", "skills"), Skills: true, Scope: machine},
		{Dir: filepath.Join(gemini, "skills"), Skills: true, Scope: machine},
	}
	if cwd != "" {
		for _, dir := range upToRepo(cwd) {
			roots = append(roots, Root{Dir: filepath.Join(dir, ".agents", "skills"), Skills: true, Scope: project})
		}
	}
	roots = append(roots,
		Root{Dir: filepath.Join(gemini, "config", "skills"), Skills: true, Scope: machine},
		Root{Dir: filepath.Join(home, ".agents", "skills"), Skills: true, Scope: machine})
	plugins := filepath.Join(gemini, "config", "plugins")
	entries, _ := os.ReadDir(plugins)
	for _, e := range entries {
		roots = append(roots, Root{Dir: filepath.Join(plugins, e.Name(), "skills"), Skills: true, Prefix: e.Name() + ":", Scope: plugged})
	}
	return roots
}}
