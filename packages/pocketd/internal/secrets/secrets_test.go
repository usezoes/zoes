package secrets

import (
	"errors"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"testing"
)

var awkward = []string{"plain", `a"b\c'd`, "two\nlines", "x\nadd-generic-password -s zoes-bot-other -a n -w cHduZWQ=", " spaces ", "-dash", "chữ ký 🔑", strings.Repeat("k", MaxValue)}

func holds(t *testing.T, s Store) {
	t.Helper()
	if _, err := s.Get("b1", "linear/header/Authorization"); !errors.Is(err, ErrNone) {
		t.Fatalf("one never set: %v", err)
	}
	for _, v := range awkward {
		if err := s.Set("b1", "linear/header/Authorization", v); err != nil {
			t.Fatalf("%q: %v", v, err)
		}
		if got, err := s.Get("b1", "linear/header/Authorization"); err != nil || got != v {
			t.Fatalf("%q came back as %q, %v", v, got, err)
		}
	}
	if _, err := s.Get("other", "n"); !errors.Is(err, ErrNone) {
		t.Fatalf("a value was run as a command: %v", err)
	}
	if err := s.Set("b1", "n", strings.Repeat("k", MaxValue+1)); !errors.Is(err, ErrTooLong) {
		t.Fatalf("too long: %v", err)
	}
	if err := errors.Join(s.Set("b1", "github/env/TOKEN", "one"), s.Set("b2", "github/env/TOKEN", "two")); err != nil {
		t.Fatal(err)
	}
	if err := errors.Join(s.Delete("b1", "github/env/TOKEN"), s.Delete("b1", "github/env/TOKEN")); err != nil {
		t.Fatalf("deleting twice: %v", err)
	}
	if _, err := s.Get("b1", "github/env/TOKEN"); !errors.Is(err, ErrNone) {
		t.Fatalf("a deleted one: %v", err)
	}
	if err := errors.Join(s.Set("b1", "github/env/TOKEN", "one"), s.DeleteAll("b1")); err != nil {
		t.Fatal(err)
	}
	for _, name := range []string{"linear/header/Authorization", "github/env/TOKEN"} {
		if _, err := s.Get("b1", name); !errors.Is(err, ErrNone) {
			t.Fatalf("%s outlived its bot: %v", name, err)
		}
	}
	if got, err := s.Get("b2", "github/env/TOKEN"); got != "two" {
		t.Fatalf("the other bot's: %q, %v", got, err)
	}
}

func TestTheKeychainHoldsEachBotsSecretsAsTheyWereGiven(t *testing.T) {
	if runtime.GOOS != "darwin" {
		t.Skip("only macOS has a Keychain")
	}
	path := filepath.Join(t.TempDir(), "test.keychain")
	run := func(args ...string) {
		t.Helper()
		if out, err := command(args...).CombinedOutput(); err != nil {
			t.Fatalf("security %v: %v %s", args, err, out)
		}
	}
	run("create-keychain", "-p", "pw", path)
	t.Cleanup(func() { command("delete-keychain", path).Run() })
	run("unlock-keychain", "-p", "pw", path)
	k := keychain{path}
	holds(t, k)
	if err := k.Set("b1", `n -w x`, "v"); !errors.Is(err, errName) {
		t.Fatalf("a name with options in it: %v", err)
	}
}

func TestTheFileHoldsEachBotsSecretsForTheUserAlone(t *testing.T) {
	path := filepath.Join(t.TempDir(), "secrets.json")
	holds(t, &file{path: path})
	at, err := os.Stat(path)
	if err != nil || runtime.GOOS != "windows" && at.Mode().Perm() != 0o600 {
		t.Fatalf("%v, %v", at.Mode(), err)
	}
}
