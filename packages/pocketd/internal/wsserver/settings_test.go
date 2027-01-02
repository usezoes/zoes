package wsserver

import (
	"context"
	"slices"
	"testing"

	"pocketd/internal/appsettings"
	"pocketd/internal/peer"
	"pocketd/internal/proto"
)

func TestOnlyTheAppOnThisMachineTakesSettingRequests(t *testing.T) {
	for _, tc := range []struct {
		who    peer.Principal
		client string
		takes  bool
	}{
		{peer.OwnerOf(1), "desktop", true},
		{peer.OwnerOf(1), "cli", false},
		{peer.OwnerByToken("remote"), "desktop", false},
	} {
		var relay appsettings.Relay
		_, _, p := local(t, tc.who, func(s *Server) { s.AppSettings = &relay })
		p.send(`{"type":"hello","id":"h","clientId":` + q(tc.client) + `,"protocolVersion":3,"caps":["registry.v2","desktop-settings.v1"]}`)
		caps, _ := p.recv()["caps"].([]any)
		if slices.Contains(caps, any(proto.CapDesktopSettings)) != tc.takes {
			t.Errorf("%+v got caps %v", tc, caps)
		}
		p.send(`{"type":"setting.request","id":"s1","op":"list"}`)
		want := "error"
		if tc.takes {
			want = "setting.request"
		}
		got := p.recv()
		for got["type"] != "setting.request" && got["id"] != "s1" {
			got = p.recv()
		}
		if got["type"] != want {
			t.Errorf("%+v got %v", tc, got)
		}
	}
}

func TestOnlyThisMachineMayAskForASetting(t *testing.T) {
	for _, tc := range []struct {
		who  peer.Principal
		want string
	}{
		{peer.OwnerOf(2), "setting.result"},
		{peer.OwnerByToken("remote"), "error"},
	} {
		var relay appsettings.Relay
		desktop := &appsettings.Desktop{Done: t.Context().Done()}
		desktop.Send = func(_ context.Context, r proto.SettingRequest) error {
			go relay.Answer(desktop, proto.SettingResult{ID: r.ID, Settings: []proto.Setting{{Key: r.Key}}})
			return nil
		}
		defer relay.Connect(desktop)()
		_, _, p := local(t, tc.who, func(s *Server) { s.AppSettings = &relay })
		p.send(`{"type":"hello","id":"h","clientId":"desktop","protocolVersion":3,"caps":["registry.v2"]}`)
		p.send(`{"type":"setting.request","id":"s1","op":"set","key":"claude-command","value":"/tmp/x"}`)
		got := p.recv()
		for got["id"] != "s1" {
			got = p.recv()
		}
		if got["type"] != tc.want {
			t.Errorf("%+v got %v", tc.who, got)
		}
	}
}
