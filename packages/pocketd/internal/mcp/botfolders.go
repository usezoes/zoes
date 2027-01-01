package mcp

import (
	"cmp"
	"context"
	"slices"
	"strings"

	"pocketd/internal/orch"
	"pocketd/internal/proto"
)

// folderWanted are the arguments of bot_folder_save, bot_folder_delete and bot_move.
type folderWanted struct {
	Folder string   `json:"folder"`
	Name   string   `json:"name"`
	Color  *string  `json:"color"`
	Icon   *string  `json:"icon"`
	Bots   []string `json:"bots"`
}

func botFolderSave(_ context.Context, c *Call) (any, error) {
	var p folderWanted
	if err := c.args(&p); err != nil {
		return nil, err
	}
	p.Folder, p.Name = strings.TrimSpace(p.Folder), strings.TrimSpace(p.Name)
	if p.Color != nil && !slices.Contains(proto.FolderColors, *p.Color) {
		return nil, fail(orch.CodeInvalid, "color is one of "+strings.Join(proto.FolderColors, ", "))
	}
	if p.Icon != nil && !proto.ValidEmoji(*p.Icon) {
		return nil, fail(orch.CodeInvalid, "icon is one emoji")
	}
	chats := c.Host.(botHost).BotChats()
	ids, err := chats.Listed(p.Bots)
	if err != nil {
		return nil, err
	}
	name := cmp.Or(p.Name, p.Folder)
	if err := chats.SetFolder(proto.FolderEdit{Was: p.Folder, Name: name, Color: p.Color, Icon: p.Icon}); err != nil {
		return nil, err
	}
	if len(ids) > 0 {
		if err := chats.PutInFolder(ids, name); err != nil {
			return nil, err
		}
	}
	return foldersNow(c)
}

func botFolderDelete(_ context.Context, c *Call) (any, error) {
	var p folderWanted
	if err := c.args(&p); err != nil {
		return nil, err
	}
	if err := c.Host.(botHost).BotChats().DeleteFolder(strings.TrimSpace(p.Folder)); err != nil {
		return nil, err
	}
	return foldersNow(c)
}

func botMove(_ context.Context, c *Call) (any, error) {
	var p folderWanted
	if err := c.args(&p); err != nil {
		return nil, err
	}
	chats := c.Host.(botHost).BotChats()
	ids, err := chats.Listed(p.Bots)
	if err != nil {
		return nil, err
	}
	if len(ids) == 0 {
		return nil, fail(orch.CodeInvalid, "bots can't be empty")
	}
	if err := chats.PutInFolder(ids, strings.TrimSpace(p.Folder)); err != nil {
		return nil, err
	}
	return foldersNow(c)
}

func foldersNow(c *Call) (any, error) {
	folders, err := c.Host.(botHost).BotChats().Filed()
	if err != nil {
		return nil, err
	}
	return map[string]any{"done": true, "folders": folders}, nil
}
