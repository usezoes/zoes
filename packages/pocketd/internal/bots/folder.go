package bots

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"io"
	"io/fs"
	"os"
	"path/filepath"
	"regexp"
	"slices"
	"strconv"
	"strings"
	"unicode"

	"pocketd/internal/orch"
	"pocketd/internal/proto"
	"pocketd/internal/timeline"
)

const (
	// maxFolder is the most text a folder is read for.
	maxFolder = 1 << 20
	// maxLeftOut is the most of what was left out that is named.
	maxLeftOut = 200
	// restTopic is the note for what the memory has no room for.
	restTopic = "more-from-before"
)

var (
	ErrFolder        = &orch.Failure{Code: proto.CodeBotInvalid, Message: "This folder can't be opened"}
	ErrNoBot         = &orch.Failure{Code: proto.CodeBotInvalid, Message: "There is no SOUL.md, AGENTS.md or MEMORY.md with text in this folder"}
	ErrFolderChanged = &orch.Failure{Code: proto.CodeBotInvalid, Message: "The folder changed since you looked at it. Pick it again"}
)

// plainKeys are the keys and passwords that timeline.Credentials doesn't find.
var plainKeys = regexp.MustCompile(strings.Join([]string{
	`(?s:-----BEGIN [A-Z ]*PRIVATE KEY-----.*?(?:-----END [A-Z ]*PRIVATE KEY-----|\z))`,
	`\b(?:AKIA[0-9A-Z]{16}|AIza[\w-]{30,}|xox[a-z]-[\w-]{10,}|gh[a-z]_\w{16,}|glpat-[\w-]{16,}|npm_\w{30,}|(?:[rsp]k_(?:live|test)|whsec)_\w{10,}|eyJ[\w-]{10,}\.[\w-]{10,}\.[\w-]*)`,
	`(?i:(?:secret|token|passw(?:or)?d|pwd|\w[_-]key|\w_pass)[\w-]*["'*` + "`" + `]*\s*[:=]\s*\S)`,
	`(?i:\b(?:password|passphrase|passcode|pin code|mật khẩu)(?:(?:\s+(?:for|to|of)\s[^.\n]{0,60}?)?\s+(?:is|là)\s+\S|\b[^.\n]{0,60}?\s(?:is|là)\s+[^\s.]*[^\s.a-z]))`,
	`://[^\s/:@]*:[^\s/@]+@`,
}, "|"))

// memory is what a bot is made with beside its soul.
type memory struct {
	lines []proto.MemoryLine
	notes map[string]string // by topic
}

// Folder is a bot kept as plain files.
type Folder struct {
	Soul  string
	Lines []string
	Notes map[string]string // by topic
	// Moved is how many lines had no room in the memory and are in the note restTopic.
	Moved   int
	LeftOut []proto.LeftOut
	// Unnamed is how many more were left out.
	Unnamed int
}

// Digest is the same for as long as what is read stays the same.
func (f Folder) Digest() string {
	raw, _ := json.Marshal(f)
	sum := sha256.Sum256(raw)
	return hex.EncodeToString(sum[:])
}

func (f *Folder) leave(name string, line int, why string) {
	if len(f.LeftOut) == maxLeftOut {
		f.Unnamed++
		return
	}
	f.LeftOut = append(f.LeftOut, proto.LeftOut{Name: name, Line: line, Why: why})
}

// reader reads the files of a folder. It follows no link: one inside may lead to what isn't to be read.
type reader struct {
	root *os.Root
	room int
	f    *Folder
}

// ReadFolder reads the bot in the folder at path: its soul, its memory and its notes. It names all else.
func ReadFolder(path string) (Folder, error) {
	f := Folder{Notes: map[string]string{}}
	root, err := os.OpenRoot(path)
	if err != nil {
		return f, ErrFolder
	}
	defer root.Close()
	entries, err := fs.ReadDir(root.FS(), ".")
	if err != nil {
		return f, ErrFolder
	}
	r := &reader{root: root, room: maxFolder, f: &f}
	has := func(name string) bool {
		return slices.ContainsFunc(entries, func(e fs.DirEntry) bool { return e.Name() == name })
	}
	soul := soulFile
	if !has(soul) {
		soul = "AGENTS.md"
	}
	for _, e := range entries {
		switch name := e.Name(); name {
		case soul:
			f.Soul = r.soul(name)
		case memoryFile:
			f.Lines = memoryOf(r.text(name))
		case notesDir:
			r.notes()
		default:
			if e.IsDir() {
				name += "/"
			}
			f.leave(name, 0, proto.LeftUnread)
		}
	}
	f.fit()
	if f.Soul == "" && len(f.Lines) == 0 && len(f.Notes) == 0 {
		return f, ErrNoBot
	}
	return f, nil
}

// text is what name holds, without the lines with a key or a password; "" for a file that is left out.
func (r *reader) text(name string) string {
	at, err := r.root.Lstat(name)
	switch {
	case err == nil && at.Mode()&fs.ModeSymlink != 0:
		r.f.leave(name, 0, proto.LeftLink)
		return ""
	case err != nil || !at.Mode().IsRegular():
		r.f.leave(name, 0, proto.LeftUnread)
		return ""
	case at.Size() > int64(r.room):
		r.f.leave(name, 0, proto.LeftBig)
		return ""
	}
	raw, err := r.read(name, at)
	if err != nil {
		r.f.leave(name, 0, proto.LeftUnread)
		return ""
	}
	if len(raw) > r.room {
		r.f.leave(name, 0, proto.LeftBig)
		return ""
	}
	r.room -= len(raw)
	text := strings.ReplaceAll(strings.ToValidUTF8(string(raw), ""), "\r\n", "\n")
	return r.withoutKeys(name, text)
}

// read is up to one byte more than there is room for of the file name, which is refused once it isn't the one at.
func (r *reader) read(name string, at fs.FileInfo) ([]byte, error) {
	file, err := r.root.Open(name)
	if err != nil {
		return nil, err
	}
	defer file.Close()
	if now, err := file.Stat(); err != nil || !os.SameFile(at, now) {
		return nil, fs.ErrInvalid
	}
	return io.ReadAll(io.LimitReader(file, int64(r.room)+1))
}

func (r *reader) withoutKeys(name, text string) string {
	found := append(timeline.Credentials(text), plainKeys.FindAllStringIndex(text, -1)...)
	slices.SortFunc(found, func(a, b []int) int { return a[0] - b[0] })
	var kept strings.Builder
	at, n, next, keyEnds := 0, 0, 0, 0
	for line := range strings.Lines(text) {
		n++
		end := at + len(line)
		for ; next < len(found) && found[next][0] < end; next++ {
			keyEnds = max(keyEnds, found[next][1])
		}
		if keyEnds > at {
			r.f.leave(name, n, proto.LeftKey)
		} else {
			kept.WriteString(line)
		}
		at = end
	}
	return kept.String()
}

func (r *reader) soul(name string) string {
	text := strings.TrimSpace(r.text(name))
	if len(text) <= proto.MaxFirstSoul {
		return text
	}
	text = strings.ToValidUTF8(text[:proto.MaxFirstSoul], "")
	if i := strings.LastIndexByte(text, '\n'); i > 0 {
		text = text[:i]
	}
	r.f.leave(name, strings.Count(text, "\n")+2, proto.LeftLong)
	return text
}

func (r *reader) notes() {
	at, err := r.root.Lstat(notesDir)
	switch {
	case err == nil && at.Mode()&fs.ModeSymlink != 0:
		r.f.leave(notesDir, 0, proto.LeftLink)
		return
	case err != nil || !at.IsDir():
		r.f.leave(notesDir, 0, proto.LeftUnread)
		return
	}
	entries, err := fs.ReadDir(r.root.FS(), notesDir)
	if err != nil {
		r.f.leave(notesDir, 0, proto.LeftUnread)
	}
	for _, e := range entries {
		name := filepath.Join(notesDir, e.Name())
		if e.IsDir() || filepath.Ext(name) != ".md" {
			if e.IsDir() {
				name += "/"
			}
			r.f.leave(name, 0, proto.LeftUnread)
			continue
		}
		if text := strings.TrimSpace(r.text(name)); text != "" {
			r.f.Notes[r.f.freeTopic(strings.TrimSuffix(e.Name(), ".md"))] = text
		}
	}
}

// freeTopic is the topic nearest to name that no note has yet.
func (f *Folder) freeTopic(name string) string {
	slug := strings.Trim(strings.Map(func(r rune) rune {
		if r = unicode.ToLower(r); r >= 'a' && r <= 'z' || r >= '0' && r <= '9' {
			return r
		}
		return '-'
	}, name), "-")
	slug = strings.Trim(slug[:min(len(slug), 56)], "-")
	if slug == "" {
		slug = "note"
	}
	for i := 1; ; i++ {
		topic := slug
		if i > 1 {
			topic += "-" + strconv.Itoa(i)
		}
		if _, ok := topicOf(topic); ok && f.Notes[topic] == "" {
			return topic
		}
	}
}

var bullet = regexp.MustCompile(`^(?:[-*+]|\d{1,3}[.)])\s+`)

// memoryOf is what file remembers: each bullet, and each paragraph beside them, without its headings.
func memoryOf(file string) []string {
	var out [][]string
	open := false
	for raw := range strings.Lines(file) {
		plain := strings.TrimSpace(raw)
		sign := bullet.FindString(plain)
		switch {
		case plain == "" || strings.HasPrefix(plain, "#") || strings.Trim(plain, "-*_") == "":
			open = false
		case sign != "" || !open:
			out, open = append(out, []string{plain[len(sign):]}), true
		default:
			out[len(out)-1] = append(out[len(out)-1], plain)
		}
	}
	var lines []string
	had := map[string]bool{"": true}
	for _, parts := range out {
		if l := oneLine(strings.Join(parts, " ")); !had[l] {
			lines, had[l] = append(lines, l), true
		}
	}
	return lines
}

// fit moves the lines the memory has no room for to a note.
func (f *Folder) fit() {
	var rest []string
	size := 0
	f.Lines = slices.DeleteFunc(f.Lines, func(l string) bool {
		if len(l) > proto.MaxMemoryLine || size+len(l)+3 > maxPart {
			rest = append(rest, "- "+l)
			return true
		}
		size += len(l) + 3
		return false
	})
	if f.Moved = len(rest); f.Moved > 0 {
		f.Notes[f.freeTopic(restTopic)] = strings.Join(rest, "\n")
	}
}

// Found is f as the user is shown it before a bot is made of it.
func (f Folder) Found(id string) proto.BotFolder {
	return proto.NewBotFolder(id, f.Soul, len(f.Lines), len(f.Notes), f.Moved, f.LeftOut, f.Unnamed, f.Digest())
}
