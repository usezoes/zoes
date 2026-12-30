package bots

import (
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"testing"
	"time"

	"pocketd/internal/proto"
)

// folderOf is a folder with files in it, by name.
func folderOf(t *testing.T, files map[string]string) string {
	t.Helper()
	dir := t.TempDir()
	for name, text := range files {
		path := filepath.Join(dir, name)
		if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(path, []byte(text), 0o600); err != nil {
			t.Fatal(err)
		}
	}
	return dir
}

func readBot(t *testing.T, dir string) Folder {
	t.Helper()
	f, err := ReadFolder(dir)
	if err != nil {
		t.Fatal(err)
	}
	return f
}

// left is what f leaves out, as "name:line why".
func left(f Folder) []string {
	var out []string
	for _, l := range f.LeftOut {
		out = append(out, fmt.Sprintf("%s:%d %s", l.Name, l.Line, l.Why))
	}
	slices.Sort(out)
	return out
}

func TestAFolderGivesASoulTheBulletsOfItsMemoryAndItsNotes(t *testing.T) {
	f := readBot(t, folderOf(t, map[string]string{
		"SOUL.md":                 "# Scout\n\nYou take bug reports.\n",
		"AGENTS.md":               "not this one",
		"MEMORY.md":               "# Memory\r\n\r\n- Ship on Fridays\r\n* Tests run\r\n  with make\r\n\r\n1. First\n2. Second\n\nA paragraph\nof two lines\n---\n- Ship on Fridays\n",
		"memory/Release Steps.md": "Tag, then push.\n",
		"memory/release-steps.md": "The other one.\n",
		"memory/archive.md":       "Old lines.\n",
		"memory/empty.md":         "\n",
		"memory/data.json":        "{}",
		"habits.json":             "{}",
		"skills/x/SKILL.md":       "x",
	}))
	if f.Soul != "# Scout\n\nYou take bug reports." {
		t.Errorf("soul %q", f.Soul)
	}
	if want := []string{"Ship on Fridays", "Tests run with make", "First", "Second", "A paragraph of two lines"}; !slices.Equal(f.Lines, want) {
		t.Errorf("lines %q", f.Lines)
	}
	if len(f.Notes) != 3 || f.Notes["archive"] != "" || f.Notes["release-steps"] == "" || f.Notes["release-steps-2"] == "" {
		t.Errorf("notes %q", f.Notes)
	}
	if want := []string{"AGENTS.md:0 unread", "habits.json:0 unread", "memory/data.json:0 unread", "skills/:0 unread"}; !slices.Equal(left(f), want) {
		t.Errorf("left out %q", left(f))
	}
	if f := readBot(t, folderOf(t, map[string]string{"AGENTS.md": "You help."})); f.Soul != "You help." || len(f.LeftOut) != 0 {
		t.Errorf("%+v", f)
	}
}

func TestAFoldersLinksAndItsEnvAreLeftOutAndNamed(t *testing.T) {
	ssh := folderOf(t, map[string]string{"id_ed25519": "PRIVATE", "note.md": "PRIVATE"})
	dir := folderOf(t, map[string]string{"SOUL.md": "You help.", ".env": "TOKEN=PRIVATE", "memory/a.md": "A note."})
	for name, to := range map[string]string{
		".ssh":           ssh,
		"MEMORY.md":      filepath.Join(ssh, "id_ed25519"),
		"memory/keys.md": filepath.Join(ssh, "note.md"),
		"memory/gone.md": "nowhere.md",
		"memory/env.md":  "../.env",
	} {
		if err := os.Symlink(to, filepath.Join(dir, name)); err != nil {
			t.Fatal(err)
		}
	}
	f := readBot(t, dir)
	if got := fmt.Sprintf("%+v", f); strings.Contains(got, "PRIVATE") {
		t.Fatalf("read past the folder: %s", got)
	}
	if want := []string{".env:0 unread", ".ssh:0 unread", "MEMORY.md:0 link", "memory/env.md:0 link", "memory/gone.md:0 link", "memory/keys.md:0 link"}; !slices.Equal(left(f), want) {
		t.Errorf("left out %q", left(f))
	}
	if len(f.Notes) != 1 {
		t.Errorf("notes %q", f.Notes)
	}

	out := folderOf(t, map[string]string{"SOUL.md": "You help."})
	if err := os.Symlink(ssh, filepath.Join(out, "memory")); err != nil {
		t.Fatal(err)
	}
	if f := readBot(t, out); len(f.Notes) != 0 || !slices.Equal(left(f), []string{"memory:0 link"}) {
		t.Errorf("%+v", f)
	}
}

func TestALineWithAKeyOrAPasswordIsLeftOutAndNamedWithoutItsText(t *testing.T) {
	f := readBot(t, folderOf(t, map[string]string{
		"SOUL.md":       "You help.\nThe password is hunter2\nBe kind.",
		"MEMORY.md":     "- Ship on Fridays\n- Bucket key AKIAIOSFODNN7EXAMPLE\n- Uses ghp_abcdefghijklmnopqrstuvwxyz0123456789\n- The password field is red\n",
		"memory/key.md": "Before\n-----BEGIN OPENSSH PRIVATE KEY-----\nb3BlbnNzaC1rZXktdjEAAAAA\n-----END OPENSSH PRIVATE KEY-----\nAfter\n",
	}))
	if f.Soul != "You help.\nBe kind." || !slices.Equal(f.Lines, []string{"Ship on Fridays", "The password field is red"}) || f.Notes["key"] != "Before\nAfter" {
		t.Errorf("%+v", f)
	}
	if want := []string{"MEMORY.md:2 key", "MEMORY.md:3 key", "SOUL.md:2 key", "memory/key.md:2 key", "memory/key.md:3 key", "memory/key.md:4 key"}; !slices.Equal(left(f), want) {
		t.Errorf("left out %q", left(f))
	}
	for line, kept := range map[string]bool{
		"AWS_SECRET_ACCESS_KEY=wJalrXUtnFEMI":            false,
		"DEPLOY_KEY=abc123":                              false,
		"db: postgres://admin:s3cr3tpw@db/app":           false,
		"The password for the server is hunter2":         false,
		"The password is swordfish":                      false,
		"The password for staging is swordfish":          false,
		"SMTP_PASS: hunter2":                             false,
		"redis://:hunter2@cache:6379":                    false,
		"Hooks sign with whsec_abcdefghijkl":             false,
		"The password box in the login form is red":      true,
		"token: 9f86d081884c7d65":                        false,
		"pwd=hunter2":                                    false,
		"Stripe is sk_live_abcdefghijkl":                 false,
		"The key: ask before you ship":                   true,
		"Docs are at https://example.com:8080/a?b=@me":   true,
		"Reset the password page when a token runs out":  true,
		"Tokens cost money, so keep answers short: yes.": true,
	} {
		f := readBot(t, folderOf(t, map[string]string{"SOUL.md": "x", "MEMORY.md": "- " + line}))
		if len(f.Lines) == 1 != kept {
			t.Errorf("%q kept %v", line, !kept)
		}
	}
}

func TestWhatTheMemoryHasNoRoomForGoesToANote(t *testing.T) {
	var file strings.Builder
	short := maxPart/(proto.MaxMemoryLine-40) + 10
	for i := range short {
		fmt.Fprintf(&file, "- %03d %s\n", i, strings.Repeat("x", proto.MaxMemoryLine-40))
	}
	file.WriteString("- long " + strings.Repeat("y", proto.MaxMemoryLine) + "\n")
	f := readBot(t, folderOf(t, map[string]string{"MEMORY.md": file.String(), "SOUL.md": strings.Repeat("soul\n", proto.MaxFirstSoul/5+10)}))
	if f.Moved < 2 || len(f.Lines)+f.Moved != short+1 || strings.Count(f.Notes[restTopic], "\n")+1 != f.Moved || !strings.Contains(f.Notes[restTopic], "- long y") {
		t.Errorf("%d lines, %d moved", len(f.Lines), f.Moved)
	}
	if len(f.Soul) > proto.MaxFirstSoul || !strings.HasSuffix(f.Soul, "\nsoul") || !slices.Equal(left(f), []string{fmt.Sprintf("SOUL.md:%d long", strings.Count(f.Soul, "\n")+2)}) {
		t.Errorf("a soul of %d, left out %q", len(f.Soul), left(f))
	}
}

func TestAFolderIsReadForAMegabyteAtMost(t *testing.T) {
	big := strings.Repeat("a line\n", maxFolder/14)
	f := readBot(t, folderOf(t, map[string]string{"SOUL.md": "You help.", "memory/a.md": big, "memory/b.md": big, "memory/c.md": big}))
	if len(f.Notes) != 1 || !slices.Equal(left(f), []string{"memory/b.md:0 big", "memory/c.md:0 big"}) {
		t.Errorf("%d notes, left out %q", len(f.Notes), left(f))
	}
	many := map[string]string{"SOUL.md": "You help."}
	for i := range maxLeftOut + 3 {
		many[fmt.Sprintf("%d.txt", i)] = "x"
	}
	if f := readBot(t, folderOf(t, many)); len(f.LeftOut) != maxLeftOut || f.Unnamed != 3 {
		t.Errorf("%d named, %d not", len(f.LeftOut), f.Unnamed)
	}
}

func TestAFolderWithoutABotIsRefused(t *testing.T) {
	for dir, want := range map[string]error{
		folderOf(t, map[string]string{"main.go": "package main"}): ErrNoBot,
		folderOf(t, map[string]string{"SOUL.md": " \n"}):          ErrNoBot,
		filepath.Join(t.TempDir(), "gone"):                        ErrFolder,
	} {
		if _, err := ReadFolder(dir); !errors.Is(err, want) {
			t.Errorf("%s: %v", dir, err)
		}
	}
}

func TestABotMadeOfAFolderRemembersItAsTheUsersWords(t *testing.T) {
	b := newWorld(t).open(t)
	dir := folderOf(t, map[string]string{"SOUL.md": "# Old name\n\nYou help.", "MEMORY.md": "- Ship on Fridays\n", "memory/steps.md": "Tag, then push."})
	seen := readBot(t, dir)
	n := proto.NewBot{Name: "Scout", Purpose: seen.Soul, Provider: "claude", Access: "auto", Folder: dir, Digest: seen.Digest()}
	x, err := b.Create("b1", n)
	if err != nil {
		t.Fatal(err)
	}
	soul, lines, err := b.Memory(x.ID)
	if err != nil || soul != "# Old name\n\nYou help.\n" || len(lines) != 1 || lines[0].Text != "Ship on Fridays" || lines[0].By != byUser || lines[0].At == 0 {
		t.Fatalf("%q %+v %v", soul, lines, err)
	}
	if got := read(t, b, x.ID, "memory/steps.md"); got != "Tag, then push.\n" {
		t.Errorf("%q", got)
	}

	if err := os.WriteFile(filepath.Join(dir, "MEMORY.md"), []byte("- Ship on Mondays\n"), 0o600); err != nil {
		t.Fatal(err)
	}
	if _, err := b.Create("b2", n); !errors.Is(err, ErrFolderChanged) {
		t.Errorf("%v", err)
	}
	if _, ok := b.Get("b2"); ok {
		t.Error("a refused bot is made")
	}
	if _, err := os.Stat(b.Dir("b2")); err == nil {
		t.Error("a refused bot is left behind")
	}
}

func TestNotesThatCantBeListedAreNamed(t *testing.T) {
	if os.Getuid() == 0 {
		t.Skip("root reads all")
	}
	dir := folderOf(t, map[string]string{"SOUL.md": "You help.", "memory/a.md": "A note."})
	if err := os.Chmod(filepath.Join(dir, "memory"), 0); err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { os.Chmod(filepath.Join(dir, "memory"), 0o700) })
	if f := readBot(t, dir); len(f.Notes) != 0 || !slices.Equal(left(f), []string{"memory:0 unread"}) {
		t.Errorf("%+v", f)
	}
}

func TestAFileFullOfKeysOrBulletsIsReadQuickly(t *testing.T) {
	var keys, bullets strings.Builder
	for i := range 60_000 {
		keys.WriteString("token=x\n")
		fmt.Fprintf(&bullets, "- %06d\n", i)
	}
	start := time.Now()
	readBot(t, folderOf(t, map[string]string{"SOUL.md": "x", "memory/a.md": keys.String()}))
	readBot(t, folderOf(t, map[string]string{"SOUL.md": "x", "MEMORY.md": bullets.String()}))
	if took := time.Since(start); took > 2*time.Second {
		t.Errorf("took %v", took)
	}
}
