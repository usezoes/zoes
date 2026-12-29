package voice

import (
	"bytes"
	"context"
	"encoding/base64"
	"encoding/binary"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"slices"
	"strconv"
	"strings"
	"sync"
	"testing"
	"time"
)

var token = "h." + base64.RawURLEncoding.EncodeToString([]byte(`{"https://api.openai.com/auth":{"chatgpt_account_id":"acct-1"}}`)) + ".s"

func fakeCodex() {
	in, _ := io.ReadAll(io.LimitReader(os.Stdin, 1))
	if len(in) == 0 {
		return
	}
	fmt.Println(`{"id":1,"result":{"userAgent":"codex"}}`)
	fmt.Println(`{"id":2,` + os.Getenv("ZOES_FAKE_CODEX") + `}`)
	io.Copy(io.Discard, os.Stdin)
}

const chunk = bytesPerSecond / 10

// $ZOES_FAKE_MIC is "speech", "silence" or "none". $ZOES_FAKE_BEAT is rewritten while the recorder lives.
func fakeRecorder() {
	mode := os.Getenv("ZOES_FAKE_MIC")
	if mode == "none" {
		fmt.Fprintln(os.Stderr, "ALSA lib noise\npocketd: no device")
		os.Exit(1)
	}
	sound := make([]byte, chunk)
	if mode == "speech" {
		for i := range sound {
			sound[i] = 7
		}
	}
	stopped := make(chan struct{})
	go func() {
		io.Copy(io.Discard, os.Stdin)
		close(stopped)
	}()
	for n := 0; ; n++ {
		if beat := os.Getenv("ZOES_FAKE_BEAT"); beat != "" {
			os.WriteFile(beat, []byte(strconv.Itoa(n)), 0o600)
		}
		os.Stdout.Write(sound)
		select {
		case <-stopped:
			if mode == "speech" {
				os.Stdout.Write(bytes.Repeat([]byte{9}, chunk))
			}
			return
		case <-time.After(5 * time.Millisecond):
		}
	}
}

// chatGPT transcribes each clip as how many tenths of a second it holds, and remembers what it got.
type chatGPT struct {
	*httptest.Server
	mu     sync.Mutex
	clips  [][]byte
	header http.Header
	status int
	// hold keeps each answer back until it closes, when set.
	hold chan struct{}
}

func (g *chatGPT) sent() [][]byte {
	g.mu.Lock()
	defer g.mu.Unlock()
	return slices.Clone(g.clips)
}

func newChatGPT(t *testing.T) *chatGPT {
	g := &chatGPT{status: http.StatusOK}
	g.Server = httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		file, head, err := r.FormFile("file")
		if err != nil || head.Filename != "audio.wav" {
			t.Errorf("no clip: %v", err)
			return
		}
		wav, _ := io.ReadAll(file)
		if string(wav[:4]) != "RIFF" || int(binary.LittleEndian.Uint32(wav[40:])) != len(wav)-44 {
			t.Errorf("not a WAV file: % x", wav[:44])
		}
		g.mu.Lock()
		g.clips = append(g.clips, wav[44:])
		g.header = r.Header
		status, hold := g.status, g.hold
		g.mu.Unlock()
		if hold != nil {
			select {
			case <-hold:
			case <-r.Context().Done():
				return
			}
		}
		w.WriteHeader(status)
		fmt.Fprintf(w, `{"text":" %d words "}`, (len(wav)-44)/chunk)
	}))
	t.Cleanup(g.Close)
	return g
}

func newCodex(t *testing.T, mic, auth string) (*Codex, *chatGPT) {
	t.Helper()
	exe, err := os.Executable()
	if err != nil {
		t.Fatal(err)
	}
	t.Setenv("ZOES_FAKE_MIC", mic)
	g := newChatGPT(t)
	c := NewCodex(CodexConfig{Recorder: []string{exe, "record-mic"}, Find: func(To) (string, []string, error) {
		return exe, append(os.Environ(), "ZOES_FAKE_CODEX="+auth), nil
	}, Accounts: func() []string { return nil }})
	c.url = g.URL
	c.t.hear, c.t.retry = 10*time.Millisecond, 10*time.Millisecond
	t.Cleanup(c.Close)
	return c, g
}

var signedIn = `"result":{"authMethod":"chatgpt","authToken":"` + token + `","requiresOpenaiAuth":true}`

func codexStart(t *testing.T, c *Codex) {
	t.Helper()
	if err := c.Start(t.Context(), To{}); err != nil {
		t.Fatal(err)
	}
}

func TestCodexStopTranscribesTheWholeRecordingToItsLastSound(t *testing.T) {
	c, g := newCodex(t, "speech", signedIn)
	codexStart(t, c)
	eventually(t, "words", func() bool { return c.Heard() != "" })
	text, err := c.Stop(t.Context())
	if err != nil {
		t.Fatal(err)
	}
	clips := g.sent()
	last := clips[len(clips)-1]
	if text != fmt.Sprintf("%d words", len(last)/chunk) || last[len(last)-1] != 9 {
		t.Fatalf("%q of %d bytes ending in %d", text, len(last), last[len(last)-1])
	}
	if g.header.Get("Authorization") != "Bearer "+token || g.header.Get("ChatGPT-Account-Id") != "acct-1" {
		t.Fatalf("%v", g.header)
	}
	if c.busy() || c.Heard() != "" {
		t.Fatal("still dictating")
	}
}

func TestCodexHeardGrowsWhileListening(t *testing.T) {
	c, _ := newCodex(t, "speech", signedIn)
	codexStart(t, c)
	eventually(t, "words", func() bool { return c.Heard() != "" })
	first := c.Heard()
	eventually(t, "more words", func() bool { return c.Heard() != first && c.Heard() != "" })
}

func TestALongRecordingIsSettledInPiecesThatTogetherHoldAllOfIt(t *testing.T) {
	c, _ := newCodex(t, "speech", signedIn)
	codexStart(t, c)
	eventually(t, "a settled piece", func() bool {
		c.Heard()
		take := c.current()
		take.mu.Lock()
		defer take.mu.Unlock()
		return take.from > 0
	})
	take := c.current()
	text, err := c.Stop(t.Context())
	if err != nil {
		t.Fatal(err)
	}
	pieces, tenths := strings.Split(strings.TrimSuffix(text, " words"), " words "), 0
	for _, piece := range pieces {
		n, _ := strconv.Atoi(piece)
		tenths += n
	}
	if len(pieces) < 2 || tenths != len(take.pcm)/chunk {
		t.Fatalf("%q of %d tenths of a second", text, len(take.pcm)/chunk)
	}
}

func TestAPieceIsCutWhereItIsQuietest(t *testing.T) {
	clip := bytes.Repeat([]byte{7}, 30*bytesPerSecond)
	quiet := 24 * bytesPerSecond
	clear(clip[quiet : quiet+bytesPerSecond/2])
	if at := pause(clip); at < quiet || at > quiet+bytesPerSecond/2 || at%2 != 0 {
		t.Fatalf("cut at %.2fs", float64(at)/bytesPerSecond)
	}
}

func TestAMicrophoneThatGivesNoSoundIsAnError(t *testing.T) {
	c, _ := newCodex(t, "silence", signedIn)
	codexStart(t, c)
	if text, err := c.Stop(t.Context()); !errors.Is(err, errSilent) {
		t.Fatalf("%q %v", text, err)
	}
}

func TestStartSaysWhyTheRecorderCouldNotRecord(t *testing.T) {
	c, _ := newCodex(t, "none", signedIn)
	if err := c.Start(t.Context(), To{}); err == nil || err.Error() != "Couldn't record from the microphone: no device" {
		t.Fatal(err)
	}
	if c.busy() {
		t.Fatal("still dictating")
	}
}

func TestCodexVoiceNeedsAChatGPTSignIn(t *testing.T) {
	for name, auth := range map[string]string{
		"signed out": `"result":{"authMethod":null,"authToken":null,"requiresOpenaiAuth":true}`,
		"an API key": `"result":{"authMethod":"apikey","authToken":"sk-1","requiresOpenaiAuth":true}`,
	} {
		c, g := newCodex(t, "speech", auth)
		if err := c.Check(t.Context()); !errors.Is(err, errCodexSignIn) {
			t.Fatalf("%s: check says %v", name, err)
		}
		if err := c.Start(t.Context(), To{}); !errors.Is(err, errCodexSignIn) || c.busy() || len(g.sent()) > 0 {
			t.Fatalf("%s: start says %v", name, err)
		}
	}
	c, _ := newCodex(t, "speech", signedIn)
	if err := c.Check(t.Context()); err != nil {
		t.Fatal(err)
	}
}

func TestASignInChatGPTRefusesAsksForANewOne(t *testing.T) {
	c, g := newCodex(t, "speech", signedIn)
	g.status = http.StatusUnauthorized
	codexStart(t, c)
	if _, err := c.Stop(t.Context()); !errors.Is(err, errCodexSignIn) {
		t.Fatal(err)
	}
	if c.busy() {
		t.Fatal("still dictating")
	}
}

func TestAStopChatGPTFailsKeepsTheWordsAlreadyHeard(t *testing.T) {
	c, g := newCodex(t, "speech", signedIn)
	codexStart(t, c)
	eventually(t, "words", func() bool { return c.Heard() != "" })
	g.mu.Lock()
	g.status = http.StatusBadGateway
	g.mu.Unlock()
	time.Sleep(50 * time.Millisecond)
	heard := c.Heard()
	if text, err := c.Stop(t.Context()); err != nil || text != heard {
		t.Fatalf("%q %v after %q", text, err, heard)
	}
}

func TestAStopChatGPTFailsKeepsWhatWasSettled(t *testing.T) {
	c, g := newCodex(t, "speech", signedIn)
	codexStart(t, c)
	take := c.current()
	take.mu.Lock()
	take.settled, take.shown = "a long piece", ""
	take.mu.Unlock()
	g.status = http.StatusBadGateway
	if text, err := c.Stop(t.Context()); err != nil || text != "a long piece" {
		t.Fatalf("%q %v", text, err)
	}
}

func TestCodexSignsInAsTheSessionItIsFor(t *testing.T) {
	codex, _ := newCodex(t, "speech", signedIn)
	find := codex.cfg.Find
	var asked []To
	codex.cfg.Find = func(to To) (string, []string, error) {
		asked = append(asked, to)
		return find(to)
	}
	d := NewDictation(newVoice(t, "ZOES_FAKE_AUTH="+`{"loggedIn":false}`), codex)
	d.Check(t.Context())
	for _, to := range []To{{"codex", "work", "/src/app"}, {"claude", "work", "/src/app"}} {
		if err := d.Start(t.Context(), to); err != nil {
			t.Fatal(err)
		}
		d.Cancel(t.Context())
	}
	if want := []To{{}, {"codex", "work", "/src/app"}, {"claude", "", "/src/app"}}; !slices.Equal(asked, want) {
		t.Fatalf("%v", asked)
	}
}

func TestAChatDictatesOnItsAccountWhenTheDefaultOneIsSignedOut(t *testing.T) {
	codex, _ := newCodex(t, "speech", `"result":{"authMethod":null,"authToken":null}`)
	signedOut := codex.cfg.Find
	codex.cfg.Find = func(to To) (string, []string, error) {
		exe, env, err := signedOut(to)
		if to.Account == "work" {
			env = append(env, "ZOES_FAKE_CODEX="+signedIn)
		}
		return exe, env, err
	}
	codex.cfg.Accounts = func() []string { return []string{"builtin", "work"} }
	d := NewDictation(newVoice(t, "ZOES_FAKE_AUTH="+`{"loggedIn":false}`), codex)
	if err := d.Check(t.Context()); err != nil {
		t.Fatal(err)
	}
	if err := d.Start(t.Context(), To{Agent: "codex", Account: "work"}); err != nil {
		t.Fatal(err)
	}
	d.Cancel(t.Context())
	if err := d.Start(t.Context(), To{Agent: "codex", Account: "builtin"}); err != errCodexSignIn {
		t.Fatal(err)
	}
}

func TestACheckOfManyAccountsTakesNoLongerThanOne(t *testing.T) {
	codex, _ := newCodex(t, "speech", "")
	codex.t.signIn = 200 * time.Millisecond
	codex.cfg.Accounts = func() []string { return make([]string, 20) }
	began := time.Now()
	if err := codex.Check(t.Context()); err == nil || time.Since(began) > 2*time.Second {
		t.Fatalf("%v after %v", err, time.Since(began))
	}
}

func TestNothingIsSentForACallerThatStoppedListening(t *testing.T) {
	c, g := newCodex(t, "speech", signedIn)
	c.t.watched = 50 * time.Millisecond
	codexStart(t, c)
	eventually(t, "words", func() bool { return c.Heard() != "" })
	time.Sleep(150 * time.Millisecond)
	before := len(g.sent())
	time.Sleep(150 * time.Millisecond)
	if after := len(g.sent()); after != before {
		t.Fatalf("%d more clips", after-before)
	}
}

func TestCancelEndsTheRecorderAndTheStopThatWaits(t *testing.T) {
	c, g := newCodex(t, "speech", signedIn)
	beat := filepath.Join(t.TempDir(), "beat")
	t.Setenv("ZOES_FAKE_BEAT", beat)
	g.hold = make(chan struct{})
	codexStart(t, c)
	stopped := make(chan error, 1)
	go func() {
		_, err := c.Stop(context.Background())
		stopped <- err
	}()
	eventually(t, "the last clip", func() bool {
		clips := g.sent()
		return len(clips) > 0 && clips[len(clips)-1][len(clips[len(clips)-1])-1] == 9
	})
	c.Cancel(t.Context())
	if err := <-stopped; !errors.Is(err, errCancelled) {
		t.Fatal(err)
	}
	if beats(beat) {
		t.Fatal("the recorder still runs")
	}
}

func TestCancelWhileListeningReleasesTheMicrophoneForTheNextStart(t *testing.T) {
	c, _ := newCodex(t, "speech", signedIn)
	beat := filepath.Join(t.TempDir(), "beat")
	t.Setenv("ZOES_FAKE_BEAT", beat)
	codexStart(t, c)
	c.Cancel(t.Context())
	eventually(t, "the recorder to end", func() bool { return !beats(beat) })
	if _, err := c.Stop(t.Context()); !errors.Is(err, errNotDictating) {
		t.Fatal(err)
	}
	codexStart(t, c)
	c.Cancel(t.Context())
	eventually(t, "the second recorder to end", func() bool { return !beats(beat) })
}

func TestACodexRecordingLeftPastTheLimitIsDropped(t *testing.T) {
	c, _ := newCodex(t, "speech", signedIn)
	c.t.maxHold = 50 * time.Millisecond
	codexStart(t, c)
	eventually(t, "the recording to be dropped", func() bool { return !c.busy() })
}

func TestACodexStartWhoseCallerLeftEndsTheRecording(t *testing.T) {
	c, _ := newCodex(t, "speech", signedIn)
	ctx, cancel := context.WithCancel(t.Context())
	cancel()
	if err := c.Start(ctx, To{}); !errors.Is(err, errCancelled) || c.busy() {
		t.Fatal(err)
	}
}

func TestDictationUsesTheChatsOwnAgentAndFallsBackToTheOther(t *testing.T) {
	claude := func(auth string) *Voice {
		return newVoice(t, fakeVar+"=boot", "ZOES_FAKE_TRANSCRIPT=claude heard", "ZOES_FAKE_AUTH="+auth)
	}
	const in, out = `{"loggedIn":true,"authMethod":"claude.ai"}`, `{"loggedIn":false}`
	const signedOut = `"result":{"authMethod":null,"authToken":null}`
	for _, c := range []struct{ agent, claude, codex, by string }{
		{"codex", in, signedIn, "codex"},
		{"claude", in, signedIn, "claude"},
		{"grok", in, signedIn, "claude"},
		{"codex", in, signedOut, "claude"},
		{"claude", out, signedIn, "codex"},
	} {
		codex, _ := newCodex(t, "speech", c.codex)
		d := NewDictation(claude(c.claude), codex)
		if err := d.Check(t.Context()); err != nil {
			t.Fatalf("%+v: %v", c, err)
		}
		if err := d.Start(t.Context(), To{Agent: c.agent}); err != nil {
			t.Fatalf("%+v: %v", c, err)
		}
		by := "claude"
		if codex.busy() {
			by = "codex"
		}
		if by != c.by {
			t.Fatalf("%+v: %s listens", c, by)
		}
		if err := d.Start(t.Context(), To{Agent: "claude"}); !errors.Is(err, errBusy) {
			t.Fatalf("%+v: a second start says %v", c, err)
		}
		eventually(t, "words", func() bool { return d.Heard() != "" })
		if text, err := d.Stop(t.Context()); err != nil || text == "" || (text == "claude heard") != (c.by == "claude") {
			t.Fatalf("%+v: %q %v", c, text, err)
		}
		d.Close()
	}
}

const claudeIn = "ZOES_FAKE_AUTH=" + `{"loggedIn":true,"authMethod":"claude.ai"}`

func TestDictationFallsBackWhenTheChatsOwnAgentNoLongerStarts(t *testing.T) {
	codex, _ := newCodex(t, "none", signedIn)
	d := NewDictation(newVoice(t, claudeIn), codex)
	if err := d.Check(t.Context()); err != nil {
		t.Fatal(err)
	}
	if err := d.Start(t.Context(), To{Agent: "codex"}); err != nil || !d.claude.busy() {
		t.Fatal(err)
	}
}

func TestACheckWhoseCallerLeftDoesNotHideAnAgent(t *testing.T) {
	codex, _ := newCodex(t, "speech", signedIn)
	d := NewDictation(newVoice(t, claudeIn), codex)
	if err := d.Check(t.Context()); err != nil {
		t.Fatal(err)
	}
	codex.checkedAt = time.Time{}
	ctx, cancel := context.WithCancel(t.Context())
	cancel()
	d.Check(ctx)
	if err := d.Start(t.Context(), To{Agent: "codex"}); err != nil || !codex.busy() {
		t.Fatalf("codex doesn't listen: %v", err)
	}
}

func TestCancelWhileStartStillChecksEndsTheStart(t *testing.T) {
	codex, _ := newCodex(t, "speech", signedIn)
	finding, found := make(chan struct{}), make(chan struct{})
	find := codex.cfg.Find
	codex.cfg.Find = func(to To) (string, []string, error) {
		codex.cfg.Find = find
		close(finding)
		<-found
		return find(to)
	}
	d := NewDictation(newVoice(t, "ZOES_FAKE_AUTH="+`{"loggedIn":false}`), codex)
	started := make(chan error, 1)
	go func() { started <- d.Start(t.Context(), To{Agent: "codex"}) }()
	<-finding
	d.Cancel(t.Context())
	close(found)
	if err := <-started; !errors.Is(err, errCancelled) || codex.busy() {
		t.Fatal(err)
	}
}

func TestDictationSaysWhyNeitherAgentCanBeUsed(t *testing.T) {
	codex, _ := newCodex(t, "speech", `"result":{"authMethod":null,"authToken":null}`)
	d := NewDictation(newVoice(t, "ZOES_FAKE_AUTH="+`{"loggedIn":false}`), codex)
	if err := d.Check(t.Context()); !errors.Is(err, errCodexSignIn) || !strings.Contains(err.Error(), "Claude Code") {
		t.Fatal(err)
	}
}
