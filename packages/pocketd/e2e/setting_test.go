//go:build unix

package e2e

import (
	"path/filepath"
	"strings"
	"testing"

	"pocketd/internal/proto"
)

// settingsDesktop is the app's connection, once pocketd sends it setting requests.
func settingsDesktop(h *Harness) *Phone {
	desktop := h.DialOwner()
	desktop.Send(map[string]any{"type": "hello", "id": "h", "clientId": proto.ClientDesktop, "protocolVersion": 3, "caps": []string{proto.CapRegistryV2, proto.CapDesktopSettings}})
	desktop.Send(map[string]any{"type": "agent.list", "id": "settings-ready"})
	desktop.WaitFor("desktop connected", func(m Message) bool { return m.Type == "agent.list" && m.ID == "settings-ready" })
	return desktop
}

func answerSetting(desktop *Phone, fields map[string]any) string {
	request := desktop.WaitFor("setting request", func(m Message) bool { return m.Type == "setting.request" })
	fields["type"], fields["id"] = "setting.result", request.ID
	desktop.Send(fields)
	return request.Raw
}

var scrollback = map[string]any{"key": "scrollback", "section": "terminal", "group": "Shell", "label": "Scrollback", "kind": "number", "value": "20000", "default": "10000"}

func (h *Harness) zoesSetting(desktop *Phone, fields map[string]any, args ...string) (request, stdout, stderr string, code int) {
	done := make(chan struct{})
	go func() {
		defer close(done)
		stdout, stderr, code = h.zoes(append([]string{"setting"}, args...)...)
	}()
	request = answerSetting(desktop, fields)
	<-done
	return request, stdout, stderr, code
}

func TestZoesListsAndChangesTheAppsSettings(t *testing.T) {
	h := Start(t, launchReady(""))
	desktop := settingsDesktop(h)
	theme := map[string]any{"key": "theme", "section": "appearance", "group": "Theme", "label": "Theme", "kind": "choice", "value": "system", "default": "system"}
	for _, tc := range []struct {
		args    []string
		answer  []any
		request string
		out     string
	}{
		{[]string{"list", "terminal"}, []any{scrollback, theme}, `"op":"list"`, "scrollback  20000  Scrollback"},
		{[]string{"get", "theme"}, []any{scrollback, theme}, `"op":"list"`, "system"},
		{[]string{"set", "scrollback", "20000"}, []any{scrollback}, `"op":"set","key":"scrollback","value":"20000"`, "scrollback = 20000"},
		{[]string{"reset", "scrollback"}, []any{scrollback}, `"op":"reset","key":"scrollback"`, "scrollback = 20000"},
	} {
		request, out, errOut, code := h.zoesSetting(desktop, map[string]any{"settings": tc.answer}, tc.args...)
		if code != 0 || out != tc.out {
			t.Fatalf("%v exited %d: %q %s", tc.args, code, out, errOut)
		}
		if !strings.Contains(request, tc.request) || strings.Contains(request, `"byAgent":true`) {
			t.Fatalf("%v asked %s", tc.args, request)
		}
	}
}

func TestZoesSaysWhyASettingDidNotChange(t *testing.T) {
	h := Start(t, launchReady(""))
	if _, errOut, code := h.zoes("setting", "set", "scrollback", "20000"); code != 1 || !strings.Contains(errOut, "Open the Zoes app") {
		t.Fatalf("with no app open exited %d: %s", code, errOut)
	}
	desktop := settingsDesktop(h)
	why := "scrollback is a number from 1000 to 100000 in steps of 1000"
	if _, _, errOut, code := h.zoesSetting(desktop, map[string]any{"error": why}, "set", "scrollback", "5"); code != 1 || !strings.Contains(errOut, why) {
		t.Fatalf("exited %d: %s", code, errOut)
	}
}

func TestAnAgentsSettingChangeSaysItIsAnAgents(t *testing.T) {
	h, phone, _, agent := chatClaude(t)
	desktop := settingsDesktop(h)
	phone.Prompt(agent, `mcp zoes_setting_set {"key":"scrollback","value":"20000"}`)
	if request := answerSetting(desktop, map[string]any{"settings": []any{scrollback}}); !strings.Contains(request, `"byAgent":true`) {
		t.Fatalf("asked %s", request)
	}
	phone.WaitFor("setting reply", saysAbout(agent, "20000"))
}

func TestAProcessInsideATerminalCannotChangeASetting(t *testing.T) {
	h := Start(t, launchReady(""))
	id := h.Spawn("/bin/sh", "-c", filepath.Join(binDir, "zoes")+" setting set permission-mode full; sleep 30")
	h.WaitScreen(id, "can only read")
}
