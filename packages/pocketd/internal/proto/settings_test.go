package proto

import "testing"

func goldenSettings() []Setting {
	return []Setting{
		{Key: "scrollback", Section: "terminal", Group: "Shell", Label: "Scrollback", Kind: "number", Value: "20000", Default: "10000",
			Range: &SettingRange{Min: 1000, Max: 100000, Step: 1000, Unit: " lines"}},
		{Key: "permission-mode", Section: "agents", Group: "New sessions", Label: "Permission mode", Hint: "Full skips every approval", Kind: "choice",
			Value: "ask", Default: "agents-settings", Options: []string{"agents-settings", "ask", "edits", "auto", "full"}, UserOnly: true},
	}
}

var settingsServerGolden = map[string]any{
	"setting_request_list": SettingRequest{Type: "setting.request", ID: "s1", Op: SettingList},
	"setting_request_set":  SettingRequest{Type: "setting.request", ID: "s2", Op: SettingSet, Key: "scrollback", Value: "20000", ByAgent: true},
	"setting_result":       NewSettingResult("1", goldenSettings()),
}

func TestASettingRequestNeedsWhatItsOpUses(t *testing.T) {
	for raw, ok := range map[string]bool{
		`{"type":"setting.request","id":"1","op":"list"}`:                            true,
		`{"type":"setting.request","id":"1","op":"set","key":"theme","value":""}`:    true,
		`{"type":"setting.request","id":"1","op":"reset","key":"theme"}`:             true,
		`{"type":"setting.request","id":"1"}`:                                        false,
		`{"type":"setting.request","id":"1","op":"drop","key":"theme"}`:              false,
		`{"type":"setting.request","id":"1","op":"reset"}`:                           false,
		`{"type":"setting.request","id":"1","op":"set","key":"theme"}`:               false,
		`{"type":"setting.request","id":"1","op":"set","key":"theme","value":20000}`: false,
		`{"type":"setting.result","id":"1","settings":[{"key":"theme"}]}`:            true,
		`{"type":"setting.result","id":"1","error":"No setting has the key \"x\""}`:  true,
		`{"type":"setting.result","id":"","error":"x"}`:                              false,
		`{"type":"setting.result","id":"1","settings":{"key":"theme"}}`:              false,
	} {
		if _, err := DecodeClient([]byte(raw)); (err == nil) != ok {
			t.Errorf("%s: %v", raw, err)
		}
	}
}
