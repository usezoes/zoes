package ops

import (
	"testing"

	"pocketd/internal/mic"
	"pocketd/internal/terminal"
)

func TestMicOpsOutsideARecordingAreErrorsButCancellingIsOk(t *testing.T) {
	c := start(t, &Server{Terminals: terminal.NewManager(), Mic: mic.NewRecorder("no-such-recorder")})
	for _, op := range []string{"mic.heard", "mic.stop"} {
		c.Send(Msg{Op: op})
		if m := recv(t, c, "error"); m.Error != mic.ErrNotRecording.Error() {
			t.Fatalf("%s: %+v", op, m)
		}
	}
	c.Send(Msg{Op: "mic.start"})
	if m := recv(t, c, "error"); m.Error == "" {
		t.Fatalf("%+v", m)
	}
	c.Send(Msg{Op: "mic.cancel"})
	recv(t, c, "ok")
}

func TestMicOpsAreRefusedWhereThereIsNoMic(t *testing.T) {
	c := start(t, &Server{Terminals: terminal.NewManager()})
	c.Send(Msg{Op: "mic.start"})
	if m := recv(t, c, "error"); m.Error != "mic unsupported" {
		t.Fatalf("%+v", m)
	}
}
