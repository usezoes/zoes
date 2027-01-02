// Package skills lists the slash commands an agent CLI offers in a project
// without running it, by reading the folders it keeps skills and commands in,
// and the skills the other CLIs keep.
package skills

import (
	"cmp"
	"io/fs"
	"maps"
	"os"
	"path/filepath"
	"slices"
	"strconv"
	"strings"

	"pocketd/internal/proto"
	"pocketd/internal/providers"
)

// Root is a folder a harness reads slash commands from.
type Root struct {
	Dir string
	// Skills: each <dir>/<name>/SKILL.md is one; otherwise each .md file below Dir is one, named by its stem.
	Skills bool
	// Prefix leads each name, as a plugin's "<plugin>:".
	Prefix string
	Scope  string
}

const (
	project = "project"
	machine = "machine"
	plugged = "plugin"
)

// Harness is an agent CLI whose slash commands can be read off disk.
type Harness struct {
	// Roots are the folders for an account's config dir, the user's home and a project's cwd, in the order the menu
	// lists them; a name seen earlier wins. cwd is "" with no project.
	Roots     func(config, home, cwd string) []Root
	SkillName func(dir, frontmatterName string) string
}

var harnesses = map[string]Harness{providers.Claude.ID: claude, providers.Codex.ID: codex, providers.Antigravity.ID: antigravity}

var codex = Harness{SkillName: codexSkillName, Roots: func(config, home, cwd string) []Root {
	var roots []Root
	if cwd != "" {
		for _, dir := range upToRepo(cwd) {
			roots = append(roots, Root{Dir: filepath.Join(dir, ".agents", "skills"), Skills: true, Scope: project})
		}
	}
	roots = append(roots, Root{Dir: filepath.Join(home, ".agents", "skills"), Skills: true, Scope: machine})
	if config != "" {
		roots = append(roots, Root{Dir: filepath.Join(config, "skills"), Skills: true, Scope: machine})
	}
	return append(roots, Root{Dir: "/etc/codex/skills", Skills: true, Scope: machine})
}}

// Place is where to look: each provider's account's config dir, the user's home and the project's folder, "" with none.
type Place struct {
	Configs   map[string]string
	Home, Cwd string
}

// found is a command and the file it was read from, its links resolved.
type found struct {
	proto.Command
	file  string
	skill bool
}

// Scan is the slash commands provider offers in p, then the skills only the other harnesses keep.
func Scan(provider string, p Place) []proto.Command {
	return Merge(provider, nil, p)
}

// Merge is listed, the commands provider's running CLI told of, with where each was found, then the skills only the
// other harnesses keep. A CLI that told of no skill gets its own from disk.
func Merge(provider string, listed []proto.Command, p Place) []proto.Command {
	own := p.read(provider)
	out := append([]proto.Command{}, listed...)
	told := false
	for i, c := range out {
		if at := slices.IndexFunc(own, func(f found) bool { return f.Name == c.Name }); at >= 0 {
			out[i].Scope, out[i].Path = own[at].Scope, own[at].Path
			told = told || own[at].skill
		}
	}
	if !told {
		for _, f := range own {
			if !slices.ContainsFunc(listed, func(c proto.Command) bool { return c.Name == f.Name }) {
				out = append(out, f.Command)
			}
		}
	}
	return p.others(provider, own, out)
}

// others adds to list the other harnesses' skills whose name it lacks, but no file provider reads itself: harnesses may
// name it differently.
func (p Place) others(provider string, own []found, list []proto.Command) []proto.Command {
	names, files := map[string]bool{}, map[string]bool{}
	for _, c := range list {
		names[c.Name] = true
	}
	for _, f := range own {
		files[f.file] = true
	}
	for _, id := range slices.Sorted(maps.Keys(harnesses)) {
		if id == provider {
			continue
		}
		for _, f := range p.read(id) {
			if !f.skill || names[f.Name] || files[f.file] {
				continue
			}
			names[f.Name], files[f.file] = true, true
			list = append(list, f.Command)
		}
	}
	return list
}

func (p Place) read(provider string) []found {
	h, ok := harnesses[provider]
	if !ok {
		return nil
	}
	var out []found
	seen := map[string]bool{}
	for _, r := range h.Roots(p.Configs[provider], p.Home, p.Cwd) {
		for _, f := range h.read(r) {
			if !seen[f.Name] {
				seen[f.Name] = true
				f.Scope, f.Path = r.Scope, p.show(f.file)
				out = append(out, f)
			}
		}
	}
	return out
}

// show is file as a menu names it: from the project's folder, else from ~.
func (p Place) show(file string) string {
	if rel, ok := within(p.Cwd, file); ok {
		return rel
	}
	if rel, ok := within(p.Home, file); ok {
		return "~/" + rel
	}
	return filepath.ToSlash(file)
}

func within(dir, file string) (string, bool) {
	if dir == "" {
		return "", false
	}
	rel, err := filepath.Rel(resolved(dir), file)
	return filepath.ToSlash(rel), err == nil && filepath.IsLocal(rel)
}

func resolved(path string) string {
	if target, err := filepath.EvalSymlinks(path); err == nil {
		return target
	}
	return path
}

const skillFile = "SKILL.md"

func (h Harness) read(r Root) []found {
	if !r.Skills {
		return commands(r)
	}
	entries, _ := os.ReadDir(r.Dir)
	var out []found
	for _, e := range entries {
		dir := filepath.Join(r.Dir, e.Name())
		file := filepath.Join(dir, skillFile)
		raw, err := os.ReadFile(file)
		if err != nil {
			continue
		}
		fm := frontmatter(string(raw))
		if fm["user-invocable"] != "false" {
			name := h.SkillName(dir, fm["name"])
			out = append(out, found{proto.Command{Name: r.Prefix + name, Description: fm["description"], ArgumentHint: fm["argument-hint"]}, resolved(file), true})
		}
	}
	return out
}

func codexSkillName(dir, name string) string {
	name = cmp.Or(name, filepath.Base(dir))
	target, err := filepath.EvalSymlinks(dir)
	if err != nil {
		return name
	}
	for dir := target; dir != filepath.Dir(dir); dir = filepath.Dir(dir) {
		for _, manifest := range []string{".codex-plugin", ".claude-plugin", ".cursor-plugin"} {
			var p *struct{ Name string }
			if readJSON(filepath.Join(dir, manifest, "plugin.json"), &p) && p != nil {
				if strings.TrimSpace(p.Name) == "" {
					p.Name = filepath.Base(dir)
				}
				return p.Name + ":" + name
			}
		}
	}
	return name
}

func commands(r Root) []found {
	var out []found
	filepath.WalkDir(r.Dir, func(path string, d fs.DirEntry, err error) error {
		if err != nil || d.IsDir() || filepath.Ext(path) != ".md" {
			return nil
		}
		raw, err := os.ReadFile(path)
		if err != nil {
			return nil
		}
		fm := frontmatter(string(raw))
		name := strings.TrimSuffix(d.Name(), ".md")
		out = append(out, found{proto.Command{Name: r.Prefix + name, Description: fm["description"], ArgumentHint: fm["argument-hint"]}, resolved(path), false})
		return nil
	})
	return out
}

// upToRepo is cwd and each folder above it up to its git repo's root; cwd alone outside a repo.
func upToRepo(cwd string) []string {
	var dirs []string
	for dir := cwd; ; dir = filepath.Dir(dir) {
		dirs = append(dirs, dir)
		if _, err := os.Stat(filepath.Join(dir, ".git")); err == nil {
			return dirs
		}
		if filepath.Dir(dir) == dir {
			return dirs[:1]
		}
	}
}

// frontmatter is the top-level scalar keys of md's leading YAML block; a folded or literal value is joined into one
// line.
func frontmatter(md string) map[string]string {
	out := map[string]string{}
	lines := strings.Split(strings.ReplaceAll(md, "\r\n", "\n"), "\n")
	if len(lines) == 0 || strings.TrimSpace(lines[0]) != "---" {
		return out
	}
	block := ""
	for _, line := range lines[1:] {
		if strings.TrimSpace(line) == "---" {
			break
		}
		if line != "" && (line[0] == ' ' || line[0] == '\t') {
			if block != "" {
				out[block] = strings.TrimSpace(out[block] + " " + strings.TrimSpace(line))
			}
			continue
		}
		block = ""
		key, value, ok := strings.Cut(line, ":")
		if !ok {
			continue
		}
		key, value = strings.TrimSpace(key), strings.TrimSpace(value)
		switch value {
		case ">", "|", ">-", "|-", ">+", "|+":
			block, value = key, ""
		}
		out[key] = unquote(value)
	}
	return out
}

func unquote(v string) string {
	if len(v) >= 2 && v[0] == '"' && v[len(v)-1] == '"' {
		if s, err := strconv.Unquote(v); err == nil {
			return s
		}
	}
	if len(v) >= 2 && v[0] == '\'' && v[len(v)-1] == '\'' {
		return strings.ReplaceAll(v[1:len(v)-1], "''", "'")
	}
	return v
}
