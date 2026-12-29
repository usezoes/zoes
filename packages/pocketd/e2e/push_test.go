package e2e

import (
	"encoding/base64"
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"slices"
	"sync"
	"testing"

	"pocketd/internal/proto"
	"pocketd/internal/push"
)

type relayed struct {
	Handle  string          `json:"handle"`
	Payload json.RawMessage `json:"payload"`
}

// relay stands in for the push relay and keeps what pocketd sends it.
type relay struct {
	mu   sync.Mutex
	sent []relayed
}

func (h *Harness) relay() *relay {
	h.t.Helper()
	r := &relay{}
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, req *http.Request) {
		body, _ := io.ReadAll(req.Body)
		var s relayed
		if err := json.Unmarshal(body, &s); err != nil {
			h.t.Errorf("the relay got %s: %v", body, err)
		}
		r.mu.Lock()
		r.sent = append(r.sent, s)
		r.mu.Unlock()
		w.Write([]byte(`{"apnsId":"x"}`))
	}))
	h.t.Cleanup(srv.Close)
	if out, code := h.Pocketd("config", "set", "push.relay", srv.URL); code != 0 {
		h.t.Fatalf("config set push.relay: %s", out)
	}
	return r
}

func (r *relay) got() []relayed {
	r.mu.Lock()
	defer r.mu.Unlock()
	return slices.Clone(r.sent)
}

const pushKey = "q83vEjRWeJCrze8SNFZ4kKvN7xI0VniQq83vEjRWeJA="

func (p *Phone) registerPush() {
	p.t.Helper()
	p.Send(map[string]any{"type": "push.register", "id": "pr", "key": pushKey, "env": "production",
		"alert":    map[string]any{"handle": "YWxlcnQ", "secret": "c2VjcmV0", "expiresAt": 1800000000},
		"prefs":    map[string]any{"needsYou": true, "done": true, "failed": true, "automations": false, "details": false},
		"frequent": true})
	if m := p.WaitFor("the register's reply", func(m Message) bool { return m.ID == "pr" }); m.Type != "ack" {
		p.t.Fatalf("push.register: %s", m.Raw)
	}
}

// putAway has the phone show another app, so alerts reach it by push.
func (p *Phone) putAway() {
	p.t.Helper()
	p.Send(map[string]any{"type": "agent.view", "id": "away", "agentIds": []string{}, "front": false})
}

// alerts are the notices the phone opens, oldest first.
func (r *relay) alerts(t *testing.T) (out []push.Notice) {
	t.Helper()
	key, _ := base64.StdEncoding.DecodeString(pushKey)
	mac, _ := os.Hostname()
	for _, s := range r.got() {
		if s.Handle != "YWxlcnQ" {
			continue
		}
		var p struct{ E string }
		var n push.Notice
		json.Unmarshal(s.Payload, &p)
		plain, err := push.Unseal(key, mac, p.E)
		if err != nil || json.Unmarshal(plain, &n) != nil {
			t.Fatalf("%v %s", err, s.Payload)
		}
		out = append(out, n)
	}
	return out
}

func TestAPhoneIsToldWhatABotSaysAndAnswersIt(t *testing.T) {
	h := Start(t, launchReady(""))
	o := h.Owner(proto.CapBots)
	chat := startBot(o, map[string]any{"purpose": "Take bug reports", "project": h.Repo})
	relay := h.relay()
	phone := h.Paired(proto.CapPush, proto.CapBots)
	phone.registerPush()
	phone.putAway()
	botSays(phone, chat, "all good")
	h.eventually("the bot's alert", func() bool { return len(relay.alerts(t)) > 0 })
	got := relay.alerts(t)[0]
	said := phone.chat("")
	if got.Bot != scout || got.Title != "Scout" || got.Line != "echo: all good" || got.Thread != "" || got.Message != said[len(said)-1].ID {
		t.Fatalf("%+v %+v", got, said)
	}
	phone.bot("react", map[string]any{"messageId": got.Message, "emoji": "👍"})
	if said = o.chat(""); len(said[len(said)-1].Reactions) != 1 {
		t.Fatalf("%+v", said)
	}
	th := startThread(h, o, chat, "Fix login", "put-file login.txt fixed")
	h.eventually("the bot's word on its thread", func() bool { return len(relay.alerts(t)) > 1 })
	for _, n := range relay.alerts(t) {
		if n.Agent == th.ID {
			t.Fatalf("told what a thread reports to its bot: %+v", n)
		}
	}
	for _, verb := range []string{"memory.get", "pause", "delete"} {
		if m := botVerb(phone, verb, map[string]any{"paused": true}); m.Type != "error" {
			t.Fatalf("a phone may %s: %s", verb, m.Raw)
		}
	}
}

func TestALiveActivityWithNothingBusyShowsTheSessionThatFinishedLast(t *testing.T) {
	h, desk, _, first := chatClaude(t)
	relay := h.relay()
	desk.Prompt(first, "hello")
	desk.WaitStatus(first, "done")
	create(desk, "r2", inRepo(h, map[string]any{"chat": true}))
	second := reply(desk, "agent.created", "error")
	last := second.AgentID
	h.WaitScreen(second.TerminalID, "fake claude ready")
	desk.Prompt(last, "hello")
	desk.WaitStatus(last, "done")

	phone := h.Paired(proto.CapPush)
	phone.registerPush()
	phone.Send(map[string]any{"type": "push.activity", "id": "pa", "activityId": "A1",
		"handle": map[string]any{"handle": "YWN0aXZpdHk", "secret": "c2VjcmV0Mw", "expiresAt": 1800000000}})
	phone.WaitFor("the activity's ack", func(m Message) bool { return m.Type == "ack" && m.ID == "pa" })

	var top struct {
		Aps struct {
			State struct {
				Unseen int `json:"unseen"`
				Top    struct {
					Slot   string `json:"slot"`
					Status string `json:"status"`
				} `json:"top"`
			} `json:"content-state"`
		} `json:"aps"`
	}
	h.eventually("the activity's update at the relay", func() bool {
		for _, s := range relay.got() {
			if s.Handle == "YWN0aXZpdHk" {
				return json.Unmarshal(s.Payload, &top) == nil
			}
		}
		return false
	})
	if st := top.Aps.State; st.Unseen != 2 || st.Top.Slot != last || st.Top.Status != "done" {
		t.Fatalf("top %+v, want %s (the first was %s)", st, last, first)
	}
}
