// Package secrets keeps the passwords and tokens the user gives a bot, each under the bot's id and a name, in the macOS
// Keychain, or in a file only the user can read where there is none.
package secrets

import (
	"bytes"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"os/exec"
	"regexp"
	"runtime"
	"strings"
	"sync"

	"pocketd/internal/atomicfile"
)

// MaxValue is the longest a secret can be: security reads a line of at most 4096 bytes, and prints the rest of a longer one.
const MaxValue = 2 << 10

var (
	ErrNone    = errors.New("no such secret")
	ErrTooLong = fmt.Errorf("A secret can be %d characters at most", MaxValue)
	errLocked  = errors.New("The Keychain didn't take the secret. Unlock it and try again")
	errName    = errors.New("invalid name of a secret")
)

// safeName is what needs no quoting on a line security reads.
var safeName = regexp.MustCompile(`^[A-Za-z0-9_./-]+$`)

type Store interface {
	Set(owner, name, value string) error
	// Get answers ErrNone for one that was never set.
	Get(owner, name string) (string, error)
	// Delete drops the secret; one that isn't there is no error.
	Delete(owner, name string) error
	// DeleteAll drops every secret of owner.
	DeleteAll(owner string) error
}

// Open is the Keychain when this user has one, else the file at path.
func Open(path string) Store {
	if runtime.GOOS == "darwin" && command("default-keychain").Run() == nil {
		return keychain{}
	}
	return &file{path: path}
}

func command(args ...string) *exec.Cmd { return exec.Command("/usr/bin/security", args...) }

// keychain files each secret under the service of its owner, in the keychain at path or else the user's default one.
type keychain struct{ path string }

func service(owner string) string { return "zoes-bot-" + owner }

func (k keychain) at(args ...string) []string {
	if k.path != "" {
		args = append(args, k.path)
	}
	return args
}

func (k keychain) Set(owner, name, value string) error {
	if len(value) > MaxValue {
		return ErrTooLong
	}
	if !safeName.MatchString(owner) || !safeName.MatchString(name) {
		return errName
	}
	// On its command line, the value would show in ps. What security prints can hold it, so that goes nowhere.
	cmd := command("-i")
	line := k.at("add-generic-password", "-U", "-s", service(owner), "-a", name, "-w", base64.StdEncoding.EncodeToString([]byte(value)))
	cmd.Stdin = strings.NewReader(strings.Join(line, " ") + "\n")
	// It can exit 0 after a command of its input failed.
	if err := cmd.Run(); err != nil {
		return errLocked
	}
	if got, err := k.Get(owner, name); err != nil || got != value {
		return errLocked
	}
	return nil
}

func (k keychain) Get(owner, name string) (string, error) {
	out, err := command(k.at("find-generic-password", "-s", service(owner), "-a", name, "-w")...).Output()
	if missing(err) {
		return "", ErrNone
	}
	if err != nil {
		return "", errLocked
	}
	value, err := base64.StdEncoding.DecodeString(string(bytes.TrimSpace(out)))
	return string(value), err
}

func (k keychain) Delete(owner, name string) error {
	return gone(command(k.at("delete-generic-password", "-s", service(owner), "-a", name)...).Run())
}

func (k keychain) DeleteAll(owner string) error {
	for {
		err := command(k.at("delete-generic-password", "-s", service(owner))...).Run()
		if err != nil {
			return gone(err)
		}
	}
}

func missing(err error) bool {
	var exit *exec.ExitError
	return errors.As(err, &exit) && exit.ExitCode() == 44
}

func gone(err error) error {
	if err == nil || missing(err) {
		return nil
	}
	return errLocked
}

type file struct {
	path string
	mu   sync.Mutex
}

func (f *file) read() (map[string]map[string]string, error) {
	all := map[string]map[string]string{}
	raw, err := os.ReadFile(f.path)
	if os.IsNotExist(err) {
		return all, nil
	}
	if err == nil && json.Unmarshal(raw, &all) != nil {
		// What json says of it could quote a secret.
		err = errors.New("the file of secrets is damaged")
	}
	return all, err
}

func (f *file) edit(do func(map[string]map[string]string)) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	all, err := f.read()
	if err != nil {
		return err
	}
	do(all)
	raw, _ := json.Marshal(all)
	return atomicfile.Write(f.path, raw, 0o600)
}

func (f *file) Set(owner, name, value string) error {
	if len(value) > MaxValue {
		return ErrTooLong
	}
	return f.edit(func(all map[string]map[string]string) {
		if all[owner] == nil {
			all[owner] = map[string]string{}
		}
		all[owner][name] = value
	})
}

func (f *file) Get(owner, name string) (string, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	all, err := f.read()
	if err != nil {
		return "", err
	}
	value, ok := all[owner][name]
	if !ok {
		return "", ErrNone
	}
	return value, nil
}

func (f *file) Delete(owner, name string) error {
	return f.edit(func(all map[string]map[string]string) { delete(all[owner], name) })
}

func (f *file) DeleteAll(owner string) error {
	return f.edit(func(all map[string]map[string]string) { delete(all, owner) })
}
