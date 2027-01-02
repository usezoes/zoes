package mcp

import (
	"context"
	"encoding/json"
	"fmt"
	"slices"
	"strings"
	"testing"

	"pocketd/internal/appsettings"
	"pocketd/internal/proto"
)

func TestAnAgentFindsAndChangesASetting(t *testing.T) {
	k := NewToolkit(newFixture(t).host)
	var asked []proto.SettingRequest
	d := &appsettings.Desktop{Done: t.Context().Done()}
	d.Send = func(_ context.Context, r proto.SettingRequest) error {
		asked = append(asked, r)
		go k.AppSettings.Answer(d, proto.SettingResult{ID: r.ID, Settings: []proto.Setting{{Key: "theme", Label: "Theme"}, {Key: "scrollback", Label: "Scrollback"}}})
		return nil
	}
	defer k.AppSettings.Connect(d)()
	call := func(name, args string) (string, bool) {
		res, _ := k.Call(t.Context(), Grant{Terminal: "t-parent"}, name, json.RawMessage(args))
		return fmt.Sprint(res), res["isError"] == false
	}
	if got, ok := call("zoes_setting_list", `{"query":"scroll"}`); !ok || !strings.Contains(got, "scrollback") || strings.Contains(got, "theme") {
		t.Errorf("listed %s", got)
	}
	for _, args := range []string{`{"key":"theme"}`, `{"key":"theme","value":"dracula","reset":true}`, `{"value":"dracula"}`} {
		if got, ok := call("zoes_setting_set", args); ok {
			t.Errorf("took %s: %s", args, got)
		}
	}
	call("zoes_setting_set", `{"key":"shell-args","value":""}`)
	call("zoes_setting_set", `{"key":"theme","reset":true}`)
	for i := range asked {
		asked[i].Type, asked[i].ID = "", ""
	}
	want := []proto.SettingRequest{{Op: "list", ByAgent: true}, {Op: "set", Key: "shell-args", ByAgent: true}, {Op: "reset", Key: "theme", ByAgent: true}}
	if !slices.Equal(asked, want) {
		t.Errorf("asked %+v", asked)
	}
}
