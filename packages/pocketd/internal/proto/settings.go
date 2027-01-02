package proto

import "slices"

// CapDesktopSettings: the client is a desktop that lists and changes its own settings when pocketd sends setting.request.
const CapDesktopSettings = "desktop-settings.v1"

const (
	SettingList  = "list"
	SettingSet   = "set"
	SettingReset = "reset"
)

const maxSettingValue = 16 << 10

// SettingRequest goes from the CLI to pocketd, and from pocketd to the desktop, under an id of pocketd's own.
type SettingRequest struct {
	Type  string `json:"type"`
	ID    string `json:"id"`
	Op    string `json:"op"`
	Key   string `json:"key,omitempty"`
	Value string `json:"value,omitempty"`
	// ByAgent says an agent asked, which may not change a UserOnly setting. Only pocketd sets it.
	ByAgent bool `json:"byAgent,omitempty"`
}

type SettingRange struct {
	Min  int    `json:"min"`
	Max  int    `json:"max"`
	Step int    `json:"step"`
	Unit string `json:"unit,omitempty"`
}

// Setting is one row of the desktop's Settings, its value written as setting.request takes it.
type Setting struct {
	Key     string        `json:"key"`
	Section string        `json:"section"`
	Group   string        `json:"group"`
	Label   string        `json:"label"`
	Hint    string        `json:"hint,omitempty"`
	Kind    string        `json:"kind"`
	Value   string        `json:"value"`
	Default string        `json:"default"`
	Options []string      `json:"options,omitempty"`
	Range   *SettingRange `json:"range,omitempty"`
	// UserOnly settings decide what agents may do, what programs run or what leaves the machine.
	UserOnly bool `json:"userOnly,omitempty"`
}

// SettingResult answers a list with every setting, and a set or reset with the one it changed.
type SettingResult struct {
	Type     string    `json:"type"`
	ID       string    `json:"id"`
	Settings []Setting `json:"settings,omitempty"`
	Error    string    `json:"error,omitempty"`
}

func NewSettingResult(id string, settings []Setting) SettingResult {
	return SettingResult{Type: "setting.result", ID: id, Settings: settings}
}

var settingVerbs = map[string]verbDecoder{
	"setting.request": func(f fields, m *ClientMessage) bool {
		return f.get("op", &m.SettingOp) && slices.Contains([]string{SettingList, SettingSet, SettingReset}, m.SettingOp) &&
			(m.SettingOp == SettingList || f.text("key", &m.Key)) &&
			(m.SettingOp != SettingSet || f.get("value", &m.Value) && len(m.Value) <= maxSettingValue)
	},
	"setting.result": func(f fields, m *ClientMessage) bool {
		r := SettingResult{ID: m.ID}
		m.SettingResult = &r
		return m.ID != "" && (!f.has("settings") || f.get("settings", &r.Settings)) && f.optionalString("error", &r.Error)
	},
}
