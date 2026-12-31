package ops

import (
	"testing"

	"pocketd/internal/terminal"
	"pocketd/internal/voice"
)

func notInstalled(t *testing.T) *Server {
	claude := voice.New(voice.Config{Dir: t.TempDir(), Find: func() (string, []string, error) { return "", nil, voice.ErrNotInstalled }})
	codex := voice.NewCodex(voice.CodexConfig{Find: func(voice.To) (string, []string, error) { return "", nil, voice.ErrCodexNotInstalled }})
	return &Server{Terminals: terminal.NewManager(), Voice: voice.NewDictation(claude, codex)}
}

var neither = voice.ErrNotInstalled.Error() + "\n" + voice.ErrCodexNotInstalled.Error()

func TestVoiceCheckRepliesWithWhyVoiceIsNotUsable(t *testing.T) {
	c := start(t, notInstalled(t))
	c.Send(Msg{Op: "voice.check"})
	if m := recv(t, c, "error"); m.Error != neither {
		t.Fatalf("%+v", m)
	}
}

func TestVoiceStartRepliesWithTheErrorThatStoppedIt(t *testing.T) {
	c := start(t, notInstalled(t))
	c.Send(Msg{Op: "voice.start"})
	if m := recv(t, c, "error"); m.Error != neither {
		t.Fatalf("%+v", m)
	}
}

func TestVoiceStopWithoutAStartIsAnError(t *testing.T) {
	c := start(t, notInstalled(t))
	c.Send(Msg{Op: "voice.stop"})
	if m := recv(t, c, "error"); m.Error != "Not dictating" {
		t.Fatalf("%+v", m)
	}
}

func TestVoiceCancelWithNothingRunningIsOk(t *testing.T) {
	c := start(t, notInstalled(t))
	c.Send(Msg{Op: "voice.cancel"})
	if m := recv(t, c, "ok"); m.Text != "" {
		t.Fatalf("%+v", m)
	}
}

func TestVoiceOpsAreRefusedWhereThereIsNoVoice(t *testing.T) {
	c := start(t, &Server{Terminals: terminal.NewManager()})
	c.Send(Msg{Op: "voice.check"})
	if m := recv(t, c, "error"); m.Error != "voice unsupported" {
		t.Fatalf("%+v", m)
	}
}

func TestVoiceHeardWithNothingListeningIsEmpty(t *testing.T) {
	c := start(t, notInstalled(t))
	c.Send(Msg{Op: "voice.heard"})
	if m := recv(t, c, "ok"); m.Text != "" {
		t.Fatalf("%+v", m)
	}
}
