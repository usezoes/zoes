package voice

import (
	"bufio"
	"bytes"
	"context"
	"encoding/binary"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"mime/multipart"
	"net/http"
	"net/textproto"
	"os"
	"os/exec"
	"slices"
	"strings"
	"sync"
	"time"

	"pocketd/internal/accounts"
	"pocketd/internal/mic"
	"pocketd/internal/providers"
)

// transcribeURL is where Codex's own apps send a dictated clip. It takes only a ChatGPT sign-in.
const transcribeURL = "https://chatgpt.com/backend-api/transcribe"

const bytesPerSecond = 2 * mic.Rate

// ErrCodexNotInstalled is what CodexConfig.Find returns when there is no codex to run.
var ErrCodexNotInstalled = errors.New("Codex isn't installed on this computer")

var (
	errCodexSignIn = errors.New("Sign in to Codex with ChatGPT to use voice")
	errSilent      = errors.New("No sound came from the microphone. Check that the right one is selected and that Zoes may use it.")
)

// CodexConfig is what Codex needs from its host.
type CodexConfig struct {
	// Find is the codex to run and the env that signs it in as to's session is; ErrCodexNotInstalled when there is none.
	Find func(to To) (exe string, env []string, err error)
	// Accounts is every codex account here.
	Accounts func() []string
	// Recorder is a command that writes the microphone to stdout as mic.Record does, until its stdin closes.
	Recorder []string
}

type codexTimings struct {
	signIn, record, flush, transcribe time.Duration
	// hear is the least time between two transcriptions of a recording that goes on, and retry the wait after one failed.
	hear, retry time.Duration
	// watched is how long after a Heard someone is still taken to be reading along.
	watched time.Duration
	maxHold time.Duration
}

var defaultCodexTimings = codexTimings{
	signIn: 10 * time.Second, record: 10 * time.Second, flush: time.Second, transcribe: 25 * time.Second,
	hear: 1500 * time.Millisecond, retry: 5 * time.Second, watched: 5 * time.Second,
	maxHold: 10 * time.Minute,
}

// piece is how much speech is transcribed again and again as it grows; a longer one is settled up to a pause.
const piece = 30 * bytesPerSecond

// Codex dictates with the sign-in of the codex installed here. The codex CLI has no dictation to drive, so pocketd
// records the microphone and sends the clip where Codex's own apps do.
type Codex struct {
	cfg    CodexConfig
	t      codexTimings
	url    string
	client *http.Client

	mu   sync.Mutex
	take *take

	checkMu   sync.Mutex
	checked   error
	checkedAt time.Time
}

func NewCodex(cfg CodexConfig) *Codex {
	return &Codex{cfg: cfg, t: defaultCodexTimings, url: transcribeURL, client: &http.Client{
		// The request carries the user's sign-in, which goes nowhere else.
		CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse },
	}}
}

type takeState int

const (
	takeStarting takeState = iota
	takeListening
	takeFinishing
)

// take is one dictation, from Start to the Stop or Cancel that ends it. Its ctx ends everything it runs.
type take struct {
	ctx    context.Context
	cancel context.CancelFunc
	token  string
	stop   func()
	// recorded closes once the recorder's last sound is in pcm, and heard once nothing transcribes it on the side.
	recorded, heard chan struct{}
	stopHearing     context.CancelFunc

	mu    sync.Mutex
	state takeState
	pcm   []byte
	// settled is the text of pcm before from, and shown the last text of all of it.
	settled, shown string
	from           int
	// asked is when Heard was last called. Nothing is sent for a caller that left without a Stop.
	asked time.Time
}

func (c *Codex) current() *take {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.take
}

func (c *Codex) busy() bool { return c.current() != nil }

func (c *Codex) drop(t *take) {
	t.cancel()
	c.mu.Lock()
	if c.take == t {
		c.take = nil
	}
	c.mu.Unlock()
}

// Check is nil when Codex is installed and one of its accounts is signed in with ChatGPT, the only login the
// transcription takes.
// The answer is kept for 30 seconds.
func (c *Codex) Check(ctx context.Context) error {
	c.checkMu.Lock()
	defer c.checkMu.Unlock()
	if !c.checkedAt.IsZero() && time.Since(c.checkedAt) < checkKeep {
		return c.checked
	}
	within, cancel := context.WithTimeout(ctx, c.t.signIn)
	defer cancel()
	_, err := c.signIn(within, To{})
	if err != nil && !errors.Is(err, ErrCodexNotInstalled) && slices.ContainsFunc(c.cfg.Accounts(), func(id string) bool {
		_, err := c.signIn(within, To{Agent: providers.Codex.ID, Account: id})
		return err == nil
	}) {
		err = nil
	}
	if ctx.Err() == nil {
		c.checked, c.checkedAt = err, time.Now()
	}
	return err
}

// Start records the microphone, and returns once it hears it.
func (c *Codex) Start(ctx context.Context, to To) error {
	c.mu.Lock()
	if c.take != nil {
		c.mu.Unlock()
		return errBusy
	}
	t := &take{recorded: make(chan struct{}), heard: make(chan struct{})}
	t.ctx, t.cancel = context.WithCancel(context.Background())
	c.take = t
	c.mu.Unlock()

	// Until it listens, the take ends with its caller.
	attached := context.AfterFunc(ctx, t.cancel)
	err := c.start(t, to)
	if !attached() || t.ctx.Err() != nil {
		err = errCancelled
	}
	if err != nil {
		c.drop(t)
		return err
	}
	expire := time.AfterFunc(c.t.maxHold, func() {
		t.mu.Lock()
		on := t.state == takeListening
		t.mu.Unlock()
		if on {
			c.drop(t)
		}
	})
	context.AfterFunc(t.ctx, func() { expire.Stop() })
	return nil
}

func (c *Codex) start(t *take, to To) error {
	var err error
	if t.token, err = c.signIn(t.ctx, to); err != nil {
		return err
	}
	if err := c.record(t); err != nil {
		return err
	}
	hearing, stop := context.WithCancel(t.ctx)
	t.stopHearing = stop
	go c.hear(hearing, t)
	t.mu.Lock()
	t.state = takeListening
	t.mu.Unlock()
	return nil
}

func (c *Codex) record(t *take) error {
	cmd := exec.CommandContext(t.ctx, c.cfg.Recorder[0], c.cfg.Recorder[1:]...)
	cmd.Env = withVars(os.Environ(), audioSession(os.Environ(), nil)...)
	var said bytes.Buffer
	cmd.Stderr = &said
	in, err := cmd.StdinPipe()
	if err != nil {
		return err
	}
	out, err := cmd.StdoutPipe()
	if err != nil {
		return err
	}
	if err := cmd.Start(); err != nil {
		return err
	}
	t.stop = func() { in.Close() }
	first := make(chan struct{})
	var ended error
	go func() {
		defer close(t.recorded)
		buf := make([]byte, 32*1024)
		for {
			n, err := out.Read(buf)
			if n > 0 {
				t.mu.Lock()
				if len(t.pcm) == 0 {
					close(first)
				}
				t.pcm = append(t.pcm, buf[:n]...)
				t.mu.Unlock()
			}
			if err != nil {
				break
			}
		}
		ended = cmd.Wait()
	}()
	select {
	case <-first:
		return nil
	case <-t.recorded:
		return fmt.Errorf("Couldn't record from the microphone: %s", lastLine(said.String(), ended))
	case <-time.After(c.t.record):
		return errSilent
	case <-t.ctx.Done():
		return errCancelled
	}
}

func lastLine(said string, err error) string {
	lines := strings.Split(strings.TrimSpace(said), "\n")
	if last := strings.TrimSpace(lines[len(lines)-1]); last != "" {
		return strings.TrimPrefix(last, "pocketd: ")
	}
	return fmt.Sprint(err)
}

func (c *Codex) hear(ctx context.Context, t *take) {
	defer close(t.heard)
	sent := 0
	for wait := c.t.hear; ; {
		select {
		case <-ctx.Done():
			return
		case <-time.After(wait):
		}
		wait = c.t.hear
		t.mu.Lock()
		clip, end, watched := t.pcm[t.from:], len(t.pcm), time.Since(t.asked) < c.t.watched
		t.mu.Unlock()
		if end == sent || !watched {
			continue
		}
		settles := len(clip) > piece
		if settles {
			clip = clip[:pause(clip[:piece])]
		}
		text, err := c.transcribe(ctx, t.token, clip)
		if err != nil {
			wait = c.t.retry
			continue
		}
		t.mu.Lock()
		if settles {
			t.settled = joined(t.settled, text)
			t.from += len(clip)
			wait = 0
		} else {
			t.shown = joined(t.settled, text)
			sent = end
		}
		t.mu.Unlock()
	}
}

// pause is where the quietest fifth of a second in the last third of clip is, so a cut there splits no word.
func pause(clip []byte) int {
	const window = bytesPerSecond / 5
	at, least := len(clip), -1
	for i := len(clip) * 2 / 3 / window * window; i+window <= len(clip); i += window {
		loud := 0
		for j := i; j < i+window; j += 2 {
			loud += abs(int(int16(binary.LittleEndian.Uint16(clip[j:]))))
		}
		if least < 0 || loud < least {
			at, least = i+window/2, loud
		}
	}
	return at
}

func abs(n int) int { return max(n, -n) }

func joined(a, b string) string { return strings.TrimSpace(a + " " + strings.TrimSpace(b)) }

// Heard is the words transcribed so far of a dictation that listens; empty when none does.
func (c *Codex) Heard() string {
	t := c.current()
	if t == nil {
		return ""
	}
	t.mu.Lock()
	defer t.mu.Unlock()
	if t.state != takeListening {
		return ""
	}
	t.asked = time.Now()
	return t.shown
}

// Stop ends the recording and returns what was said, trimmed; empty when nothing was. When the last words can't be
// transcribed it returns those before them, so a dropped connection doesn't lose a long dictation.
func (c *Codex) Stop(ctx context.Context) (string, error) {
	t := c.current()
	if t == nil {
		return "", errNotDictating
	}
	t.mu.Lock()
	if t.state != takeListening {
		t.mu.Unlock()
		return "", errNotDictating
	}
	t.state = takeFinishing
	t.mu.Unlock()
	defer c.drop(t)
	defer context.AfterFunc(ctx, t.cancel)()

	t.stop()
	t.stopHearing()
	<-t.heard
	select {
	case <-t.recorded:
	case <-time.After(c.t.flush):
	}
	t.mu.Lock()
	clip, silent, text := t.pcm[t.from:], !slices.ContainsFunc(t.pcm, func(b byte) bool { return b != 0 }), t.settled
	heard := t.shown
	if len(heard) < len(text) {
		heard = text
	}
	t.mu.Unlock()
	if silent {
		return "", errSilent
	}
	if len(clip) > 0 {
		last, err := c.transcribe(t.ctx, t.token, clip)
		switch {
		case t.ctx.Err() != nil:
			return "", errCancelled
		case err != nil && heard != "":
			return heard, nil
		case err != nil:
			return "", err
		}
		text = joined(text, last)
	}
	if t.ctx.Err() != nil {
		return "", errCancelled
	}
	return text, nil
}

// Cancel drops a dictation in progress, and what it recorded with it.
func (c *Codex) Cancel(context.Context) error {
	c.Close()
	return nil
}

func (c *Codex) Close() {
	if t := c.current(); t != nil {
		c.drop(t)
	}
}

func (c *Codex) transcribe(ctx context.Context, token string, pcm []byte) (string, error) {
	ctx, cancel := context.WithTimeout(ctx, c.t.transcribe)
	defer cancel()
	var body bytes.Buffer
	form := multipart.NewWriter(&body)
	file, _ := form.CreatePart(textproto.MIMEHeader{
		"Content-Disposition": {`form-data; name="file"; filename="audio.wav"`}, "Content-Type": {"audio/wav"}})
	file.Write(wavHeader(len(pcm)))
	file.Write(pcm)
	form.Close()
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, c.url, &body)
	if err != nil {
		return "", err
	}
	req.Header.Set("Content-Type", form.FormDataContentType())
	req.Header.Set("Authorization", "Bearer "+token)
	req.Header.Set("User-Agent", "Zoes")
	if id := accounts.ChatGPTAccount(token); id != "" {
		req.Header.Set("ChatGPT-Account-Id", id)
	}
	res, err := c.client.Do(req)
	switch {
	case errors.Is(err, context.Canceled):
		return "", errCancelled
	case err != nil:
		return "", errors.New("Couldn't reach ChatGPT to transcribe what you said")
	}
	defer res.Body.Close()
	switch res.StatusCode {
	case http.StatusOK:
	case http.StatusUnauthorized, http.StatusForbidden:
		return "", errCodexSignIn
	case http.StatusTooManyRequests:
		return "", errors.New("ChatGPT is limiting voice for your account. Try again later.")
	default:
		return "", fmt.Errorf("ChatGPT couldn't transcribe what you said (HTTP %d)", res.StatusCode)
	}
	var said struct {
		Text string `json:"text"`
	}
	if err := json.NewDecoder(io.LimitReader(res.Body, 1<<20)).Decode(&said); err != nil {
		return "", errors.New("Couldn't read ChatGPT's transcript")
	}
	return strings.TrimSpace(said.Text), nil
}

func wavHeader(size int) []byte {
	h := make([]byte, 0, 44)
	le := binary.LittleEndian
	h = le.AppendUint32(append(h, "RIFF"...), uint32(36+size))
	h = le.AppendUint32(append(h, "WAVEfmt "...), 16)
	h = le.AppendUint16(le.AppendUint16(h, 1), 1) // PCM, mono
	h = le.AppendUint32(le.AppendUint32(h, mic.Rate), bytesPerSecond)
	h = le.AppendUint16(le.AppendUint16(h, 2), 16)
	return le.AppendUint32(append(h, "data"...), uint32(size))
}

// signIn is the ChatGPT token codex signs in with. It asks codex, which keeps it in a file or the keychain and
// renews it when it is due.
func (c *Codex) signIn(ctx context.Context, to To) (string, error) {
	exe, env, err := c.cfg.Find(to)
	if err != nil {
		return "", err
	}
	ctx, cancel := context.WithTimeout(ctx, c.t.signIn)
	cmd := exec.CommandContext(ctx, exe, "app-server")
	cmd.Env = env
	cmd.Dir, _ = os.UserHomeDir()
	in, err := cmd.StdinPipe()
	if err != nil {
		cancel()
		return "", err
	}
	out, err := cmd.StdoutPipe()
	if err != nil {
		cancel()
		return "", err
	}
	if err := cmd.Start(); err != nil {
		cancel()
		return "", err
	}
	// A process that codex started can hold the pipe open past the kill.
	context.AfterFunc(ctx, func() { out.Close() })
	defer func() {
		// An npm codex is a script that runs the real one, which only leaves by itself when stdin closes.
		in.Close()
		go func() {
			defer cancel()
			defer time.AfterFunc(time.Second, cancel).Stop()
			io.Copy(io.Discard, out)
			cmd.Wait()
		}()
	}()
	io.WriteString(in, `{"id":1,"method":"initialize","params":{"clientInfo":{"name":"zoes","title":null,"version":"0"},"capabilities":null}}`+"\n"+
		`{"method":"initialized"}`+"\n"+
		`{"id":2,"method":"getAuthStatus","params":{"includeToken":true,"refreshToken":false}}`+"\n")
	lines := bufio.NewScanner(out)
	lines.Buffer(nil, 1<<20)
	for lines.Scan() {
		var m struct {
			ID     any `json:"id"`
			Result *struct {
				AuthMethod string `json:"authMethod"`
				AuthToken  string `json:"authToken"`
			} `json:"result"`
		}
		if json.Unmarshal(lines.Bytes(), &m) != nil || m.ID != 2. {
			continue
		}
		switch {
		case m.Result == nil:
			return "", errors.New("Update Codex to use voice")
		case m.Result.AuthMethod != "chatgpt" || m.Result.AuthToken == "":
			return "", errCodexSignIn
		}
		return m.Result.AuthToken, nil
	}
	if ctx.Err() == context.Canceled {
		return "", errCancelled
	}
	return "", errors.New("Couldn't read Codex's sign-in status")
}
