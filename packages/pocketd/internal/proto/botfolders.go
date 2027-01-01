package proto

import (
	"slices"
	"strings"
)

// FolderColors are what a BotFolder can be drawn in.
var FolderColors = []string{"blue", "red", "green", "amber", "purple", "gray"}

// BotFolder is a named box of bots and groups. Its name is its own, in any case.
type BotFolder struct {
	Name  string `json:"name"`
	Color string `json:"color"`
	// Icon is an emoji; "" is a folder in its color.
	Icon string `json:"icon,omitempty"`
	// Members are the ids of the bots and groups in it. Each is in one folder at most.
	Members []string `json:"members"`
}

// FolderEdit is what bots.folder.set makes of the folder Was, or of a new one for "". One that has Name already is
// changed then, so that a retry makes no second. Nil leaves a field as it is.
type FolderEdit struct {
	Was, Name   string
	Color, Icon *string
}

// FolderVerb is what a bots.folder.* message carries.
type FolderVerb struct {
	Edit FolderEdit
	// Name is the folder the message is about; "" is none, for bots.folder.put.
	Name    string
	Members []string
}

var folderVerbs = map[string]verbDecoder{
	"bots.folder.set": folderVerb(func(f fields, v *FolderVerb) bool {
		e := &v.Edit
		return f.optionalString("was", &e.Was) && f.text("name", &e.Name) &&
			f.optionalText("color", &e.Color) && (e.Color == nil || slices.Contains(FolderColors, *e.Color)) &&
			f.optionalText("icon", &e.Icon) && (e.Icon == nil || ValidEmoji(*e.Icon))
	}),
	"bots.folder.delete": folderVerb(func(f fields, v *FolderVerb) bool { return f.text("name", &v.Name) }),
	"bots.folder.put": folderVerb(func(f fields, v *FolderVerb) bool {
		return f.optionalString("name", &v.Name) && f.get("members", &v.Members) && len(v.Members) > 0
	}),
}

func folderVerb(decode func(fields, *FolderVerb) bool) verbDecoder {
	return func(f fields, m *ClientMessage) bool {
		m.Folder = &FolderVerb{}
		return decode(f, m.Folder)
	}
}

// Same is whether name is f's, in any case.
func (f BotFolder) Same(name string) bool { return strings.EqualFold(f.Name, name) }

// BotFolders is every folder, in the order they were made, sent whole on hello and on each change.
type BotFolders struct {
	Type    string      `json:"type"`
	Folders []BotFolder `json:"folders"`
}

func NewBotFolders(folders []BotFolder) BotFolders {
	return BotFolders{"bots.folders", orEmpty(folders)}
}
