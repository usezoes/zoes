package appsettings

import (
	"context"
	"errors"
	"testing"

	"pocketd/internal/proto"
)

func answering(r *Relay, answer func(proto.SettingRequest) proto.SettingResult) *Desktop {
	d := &Desktop{Done: make(chan struct{})}
	d.Send = func(_ context.Context, req proto.SettingRequest) error {
		res := answer(req)
		res.ID = req.ID
		go r.Answer(d, res)
		return nil
	}
	return d
}

func TestWithNoDesktopTheRequestSaysToOpenTheApp(t *testing.T) {
	var r Relay
	if _, err := r.Ask(t.Context(), proto.SettingRequest{Op: proto.SettingList}); !errors.Is(err, ErrNoDesktop) {
		t.Fatal(err)
	}
}

func TestTheDesktopThatConnectedLastAnswersAndTheOneBeforeOnceItLeaves(t *testing.T) {
	var r Relay
	named := func(name string) func(proto.SettingRequest) proto.SettingResult {
		return func(req proto.SettingRequest) proto.SettingResult {
			return proto.SettingResult{Settings: []proto.Setting{{Key: req.Key, Value: name}}}
		}
	}
	r.Connect(answering(&r, named("first")))
	leave := r.Connect(answering(&r, named("second")))
	for _, want := range []string{"second", "first"} {
		got, err := r.Ask(t.Context(), proto.SettingRequest{Op: proto.SettingReset, Key: "theme"})
		if err != nil || len(got) != 1 || got[0].Value != want || got[0].Key != "theme" {
			t.Fatalf("got %v, %v, want %s", got, err, want)
		}
		leave()
	}
}

func TestARefusalIsTheError(t *testing.T) {
	var r Relay
	r.Connect(answering(&r, func(proto.SettingRequest) proto.SettingResult {
		return proto.SettingResult{Error: "No setting has the key x"}
	}))
	if _, err := r.Ask(t.Context(), proto.SettingRequest{Op: proto.SettingReset, Key: "x"}); err == nil || err.Error() != "No setting has the key x" {
		t.Fatal(err)
	}
}

func TestADesktopThatLeavesMidRequestEndsIt(t *testing.T) {
	var r Relay
	done := make(chan struct{})
	r.Connect(&Desktop{Done: done, Send: func(context.Context, proto.SettingRequest) error { close(done); return nil }})
	if _, err := r.Ask(t.Context(), proto.SettingRequest{Op: proto.SettingList}); !errors.Is(err, errGone) {
		t.Fatal(err)
	}
}

func TestFindKeepsTheSettingsThatHoldEveryWord(t *testing.T) {
	list := []proto.Setting{
		{Key: "terminal-size", Section: "terminal", Label: "Size"},
		{Key: "code-size", Section: "appearance", Label: "Code size"},
		{Key: "blink", Section: "terminal", Label: "Blink"},
	}
	for query, want := range map[string]int{"": 3, "Terminal SIZE": 1, "size": 2, "terminal volume": 0} {
		if got := Find(list, query); len(got) != want {
			t.Errorf("%q found %v", query, got)
		}
	}
	if len(list) != 3 || list[1].Key != "code-size" {
		t.Fatal("Find changed its input")
	}
}
