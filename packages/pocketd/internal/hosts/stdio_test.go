package hosts

import (
	"context"
	"errors"
	"fmt"
	"io"
	"net"
	"os"
	"path/filepath"
	"runtime"
	"strconv"
	"strings"
	"sync/atomic"
	"syscall"
	"testing"
	"time"
)

func TestStdioForwardConnectsToPocketdAndClosesOnStop(t *testing.T) {
	if runtime.GOOS == "windows" {
		t.Skip("fake ssh is a shell script")
	}
	for _, test := range []struct {
		name   string
		target string
		owner  Owner
	}{
		{name: "remote Unix socket", target: "/home/dev/.zoes/pocketd.sock"},
		{name: "paired owner port", target: "127.0.0.1:4519", owner: Owner{Port: 4519, Token: "paired-token"}},
	} {
		t.Run(test.name, func(t *testing.T) {
			dir, err := os.MkdirTemp(socketBase(), "stdio")
			if err != nil {
				t.Fatal(err)
			}
			t.Cleanup(func() { os.RemoveAll(dir) })
			const ssh = `#!/bin/sh
set -eu
target=
while [ "$#" -gt 0 ]; do
    case "$1" in
        -L) exit 1 ;;
        -W) target="$2"; shift ;;
    esac
    shift
done
[ "$target" = "$TEST_TARGET" ]
IFS= read -r request
if [ -n "$TEST_TOKEN" ]; then
    case "$request" in *'"op":"auth"'*'"token":"'"$TEST_TOKEN"'"'*) ;; *) exit 1 ;; esac
    printf '%s\n' '{"ev":"ok"}'
    IFS= read -r request
fi
case "$request" in *'"op":"status"'*) ;; *) exit 1 ;; esac
printf '%s\n' '{"status":{"version":"stdio"}}'
`
			if err := os.WriteFile(filepath.Join(dir, "ssh"), []byte(ssh), 0o700); err != nil {
				t.Fatal(err)
			}
			m := &Manager{
				paths: Paths{Home: dir},
				env: func() []string {
					return []string{"PATH=" + dir, "TEST_TARGET=" + test.target, "TEST_TOKEN=" + test.owner.Token}
				},
			}
			h := addressHost(22, "dev", "")
			socket := m.paths.Socket(h.ID)
			var lastErr atomic.Value
			stop, err := m.startStdioForward(t.Context(), h, Probe{Home: "/home/dev/", Dir: ".zoes"}, socket, test.owner, &lastErr)
			if err != nil {
				t.Fatal(err)
			}
			defer stop()
			st, err := status(socket, test.owner.Token, 5*time.Second)
			if err != nil || st.Version != "stdio" {
				t.Fatalf("SSH stdio did not reach pocketd: %+v %v", st, err)
			}
			stop()
			if conn, err := net.Dial("unix", socket); err == nil {
				conn.Close()
				t.Fatal("the socket still accepts connections after stopping the host")
			}
		})
	}
}

// stdioTo is a supervisor watching pocketd through stdio forwards whose nth ssh runs the nth of scripts, then the last again.
func stdioTo(t *testing.T, scripts ...string) (s *supervisor, socket string, lastErr *atomic.Value) {
	t.Helper()
	if runtime.GOOS == "windows" {
		t.Skip("fake ssh is a shell script")
	}
	dir, err := os.MkdirTemp(socketBase(), "stdio")
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { os.RemoveAll(dir) })
	ssh := "#!/bin/sh\necho >> \"$0.runs\"\ncase $(($(wc -l < \"$0.runs\"))) in\n"
	for i, script := range scripts {
		n := fmt.Sprint(i + 1)
		if i == len(scripts)-1 {
			n = "*"
		}
		ssh += n + ") " + script + " ;;\n"
	}
	if err := os.WriteFile(filepath.Join(dir, "ssh"), []byte(ssh+"esac\n"), 0o700); err != nil {
		t.Fatal(err)
	}
	s, _, _ = watching(t, func(int32) bool { return false })
	s.within = 5 * time.Second
	s.m.paths = Paths{Home: dir}
	s.m.env = func() []string { return []string{"PATH=" + dir + ":/usr/bin:/bin"} }
	h := addressHost(22, "dev", "")
	socket, lastErr = s.m.paths.Socket(h.ID), &atomic.Value{}
	stop, err := s.m.startStdioForward(t.Context(), h, Probe{Home: "/home/dev", Dir: ".zoes"}, socket, Owner{}, lastErr)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(stop)
	return s, socket, lastErr
}

const (
	sshAnswers   = `read -r request; echo '{"status":{"version":"stdio"}}'`
	sshThrottled = `echo 'Connection closed by 127.0.0.1 port 22' >&2; exit 255`
	sshNoPocketd = `echo 'channel 0: open failed: connect failed: open failed' >&2; echo 'stdio forwarding failed' >&2; exit 255`
)

func TestAStdioForwardClosesItsConnectionWhenSSHExits(t *testing.T) {
	_, socket, _ := stdioTo(t, sshNoPocketd)
	if _, err := status(socket, "", 5*time.Second); !errors.Is(err, errClosed) {
		t.Fatalf("err = %v", err)
	}
}

func TestAnOnlineHostWhoseStdioForwardFailsToSignInOnceStaysOnline(t *testing.T) {
	s, socket, lastErr := stdioTo(t, sshAnswers, sshThrottled, sshThrottled, sshAnswers, sshNoPocketd)
	e, failure := s.watch(context.Background(), socket, "", 1, &Backoff{}, lastErr)
	if e != endFailed || failure != FailNotRunning {
		t.Fatalf("%v %q", e, failure)
	}
	runs, err := os.ReadFile(filepath.Join(s.m.paths.Home, "ssh.runs"))
	if err != nil || len(runs) != 5 {
		t.Fatalf("the link ended after %d checks, want 5: %v", len(runs), err)
	}
}

func TestAStdioForwardThatKeepsFailingToSignInEndsTheLinkWithItsReason(t *testing.T) {
	s, socket, lastErr := stdioTo(t, sshAnswers, sshThrottled)
	if e, failure := s.watch(context.Background(), socket, "", 1, &Backoff{}, lastErr); e != endFailed || failure != FailThrottled {
		t.Fatalf("%v %q", e, failure)
	}
}

func TestAnotherConnectionEndingDoesNotHideWhyAStatusCheckFailed(t *testing.T) {
	s, socket, lastErr := stdioTo(t, sshAnswers, sshThrottled, sshAnswers, sshAnswers, sshNoPocketd)
	runs := func() int {
		b, _ := os.ReadFile(filepath.Join(s.m.paths.Home, "ssh.runs"))
		return len(b)
	}
	other := make(chan error, 1)
	go func() {
		for runs() < 2 {
			time.Sleep(time.Millisecond)
		}
		// Past the failed check's end, inside the wait for the tunnel to exit.
		time.Sleep(exitWithin / 5)
		_, err := status(socket, "", 5*time.Second)
		other <- err
	}()
	s.watch(context.Background(), socket, "", 1, &Backoff{}, lastErr)
	if err := <-other; err != nil {
		t.Fatal(err)
	}
	if n := runs(); n != 5 {
		t.Fatalf("the link ended after %d connections, want 5", n)
	}
}

func shortQuiet(t *testing.T) {
	old := quietWithin
	quietWithin = 3 * time.Second
	t.Cleanup(func() { quietWithin = old })
}

func TestAStdioForwardKeepsAReplyThatOutlastsTheRequestsEnd(t *testing.T) {
	shortQuiet(t)
	_, socket, _ := stdioTo(t, `cat > /dev/null; for i in 1 2 3 4; do sleep 1; echo $i; done`)
	c, err := net.Dial("unix", socket)
	if err != nil {
		t.Fatal(err)
	}
	defer c.Close()
	c.(*net.UnixConn).CloseWrite()
	if got, err := io.ReadAll(c); err != nil || string(got) != "1\n2\n3\n4\n" {
		t.Fatalf("%q %v", got, err)
	}
}

func TestAStdioForwardEndsSSHOnceTheClientIsGone(t *testing.T) {
	shortQuiet(t)
	_, socket, _ := stdioTo(t, `echo $$ > "$0.pid"; exec sleep 60`)
	if _, err := status(socket, "", time.Second); err == nil {
		t.Fatal("an ssh that says nothing answered")
	}
	b, err := os.ReadFile(filepath.Join(filepath.Dir(filepath.Dir(socket)), "ssh.pid"))
	if err != nil {
		t.Fatal(err)
	}
	pid, err := strconv.Atoi(strings.TrimSpace(string(b)))
	if err != nil {
		t.Fatal(err)
	}
	ssh, err := os.FindProcess(pid)
	if err != nil {
		t.Fatal(err)
	}
	for deadline := time.Now().Add(10 * time.Second); ssh.Signal(syscall.Signal(0)) == nil; time.Sleep(20 * time.Millisecond) {
		if time.Now().After(deadline) {
			t.Fatal("ssh outlived its client")
		}
	}
}
