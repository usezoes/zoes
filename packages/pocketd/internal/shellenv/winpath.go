package shellenv

import (
	"slices"
	"strings"
)

// WithFolders is env with the folders its Windows PATH lacks added to the end, so what it already finds comes first.
func WithFolders(env, folders []string) []string {
	at := -1
	var path []string
	for i, kv := range env {
		// Windows env names ignore case; the last entry wins.
		if k, v, _ := strings.Cut(kv, "="); strings.EqualFold(k, "PATH") {
			at, path = i, strings.Split(v, ";")
		}
	}
	folded := func(dir string) string {
		short := strings.TrimRight(dir, `\`)
		// `C:\` is the drive's root, but `C:` is the folder it is currently in.
		if short != dir && strings.HasSuffix(short, ":") {
			short += `\`
		}
		return strings.ToLower(short)
	}
	seen := map[string]bool{}
	for _, dir := range path {
		seen[folded(dir)] = true
	}
	added := len(path)
	for _, dir := range folders {
		if dir != "" && !seen[folded(dir)] {
			seen[folded(dir)] = true
			path = append(path, dir)
		}
	}
	if len(path) == added {
		return env
	}
	out := slices.Clone(env)
	if at < 0 {
		return append(out, "Path="+strings.Join(path, ";"))
	}
	k, _, _ := strings.Cut(out[at], "=")
	out[at] = k + "=" + strings.Join(path, ";")
	return out
}
