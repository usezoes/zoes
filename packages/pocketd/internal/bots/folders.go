package bots

import (
	"slices"
	"strings"

	"pocketd/internal/names"
	"pocketd/internal/orch"
	"pocketd/internal/proto"
)

var (
	ErrNoFolder     = &orch.Failure{Code: orch.CodeNotFound, Message: "There is no such folder"}
	ErrFolderName   = &orch.Failure{Code: proto.CodeBotInvalid, Message: "A folder needs a name"}
	ErrFolderTaken  = &orch.Failure{Code: proto.CodeBotInvalid, Message: "There is a folder with that name already"}
	ErrFolderMember = &orch.Failure{Code: proto.CodeUnknownBot, Message: "This bot or group was deleted"}
)

// Folders is every folder, in the order they were made.
func (b *Bots) Folders() ([]proto.BotFolder, error) {
	rows, err := b.db.Query(`SELECT f.name, f.color, f.icon, COALESCE(m.member, '') FROM zoes_bot_folders f
		LEFT JOIN zoes_bot_folder_members m ON m.folder = f.name ORDER BY f.position, m.rowid`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []proto.BotFolder
	for rows.Next() {
		f, member := proto.BotFolder{Members: []string{}}, ""
		if err := rows.Scan(&f.Name, &f.Color, &f.Icon, &member); err != nil {
			return nil, err
		}
		if len(out) == 0 || out[len(out)-1].Name != f.Name {
			out = append(out, f)
		}
		if member != "" {
			last := &out[len(out)-1]
			last.Members = append(last.Members, member)
		}
	}
	return out, rows.Err()
}

// foldersChanged tells subscribers; mu is held.
func (b *Bots) foldersChanged() error {
	folders, err := b.Folders()
	if err == nil {
		b.hub.Publish(proto.NewBotFolders(folders))
	}
	return err
}

// SetFolder makes or changes a folder as e says.
func (b *Bots) SetFolder(e proto.FolderEdit) error {
	b.mu.Lock()
	defer b.mu.Unlock()
	folders, err := b.Folders()
	if err != nil {
		return err
	}
	name := names.Clip(e.Name)
	if name == "" {
		return ErrFolderName
	}
	named := slices.IndexFunc(folders, func(f proto.BotFolder) bool { return f.Same(name) })
	at := named
	if e.Was != "" {
		at = slices.IndexFunc(folders, func(f proto.BotFolder) bool { return f.Same(e.Was) })
		if at < 0 {
			return ErrNoFolder
		}
		if named >= 0 && named != at {
			return ErrFolderTaken
		}
	}
	if at < 0 {
		f := proto.BotFolder{Color: proto.FolderColors[len(folders)%len(proto.FolderColors)]}
		set(&f.Color, e.Color)
		set(&f.Icon, e.Icon)
		_, err = b.db.Exec(`INSERT INTO zoes_bot_folders (name, color, icon, position) VALUES (?, ?, ?, (SELECT COALESCE(MAX(position), 0) + 1 FROM zoes_bot_folders))`,
			name, f.Color, f.Icon)
	} else {
		f := folders[at]
		set(&f.Color, e.Color)
		set(&f.Icon, e.Icon)
		_, err = b.db.Exec(`UPDATE zoes_bot_folders SET name = ?, color = ?, icon = ? WHERE name = ?`, name, f.Color, f.Icon, f.Name)
	}
	if err != nil {
		return err
	}
	return b.foldersChanged()
}

// DeleteFolder takes the folder away. What is in it stays, in no folder.
func (b *Bots) DeleteFolder(name string) error {
	b.mu.Lock()
	defer b.mu.Unlock()
	f, err := b.folder(name)
	if err != nil {
		return err
	}
	if _, err := b.db.Exec(`DELETE FROM zoes_bot_folders WHERE name = ?`, f.Name); err != nil {
		return err
	}
	return b.foldersChanged()
}

// PutInFolder moves the bots and groups members into the folder name, or out of theirs for "".
func (b *Bots) PutInFolder(members []string, name string) error {
	b.mu.Lock()
	defer b.mu.Unlock()
	for _, id := range members {
		if b.group(id) == nil && !slices.ContainsFunc(b.bots, func(x proto.Bot) bool { return x.ID == id }) {
			return ErrFolderMember
		}
	}
	var f proto.BotFolder
	if name != "" {
		var err error
		if f, err = b.folder(name); err != nil {
			return err
		}
	}
	tx, err := b.db.Begin()
	if err != nil {
		return err
	}
	defer tx.Rollback()
	for _, id := range members {
		if name == "" {
			_, err = tx.Exec(`DELETE FROM zoes_bot_folder_members WHERE member = ?`, id)
		} else {
			_, err = tx.Exec(`INSERT INTO zoes_bot_folder_members (member, folder) VALUES (?, ?) ON CONFLICT (member) DO UPDATE SET folder = excluded.folder`, id, f.Name)
		}
		if err != nil {
			return err
		}
	}
	if err := tx.Commit(); err != nil {
		return err
	}
	return b.foldersChanged()
}

func (b *Bots) folder(name string) (proto.BotFolder, error) {
	folders, err := b.Folders()
	if err != nil {
		return proto.BotFolder{}, err
	}
	if i := slices.IndexFunc(folders, func(f proto.BotFolder) bool { return f.Same(name) }); i >= 0 {
		return folders[i], nil
	}
	return proto.BotFolder{}, ErrNoFolder
}

// FiledFolder is a folder as a bot reads it.
type FiledFolder struct {
	Name  string        `json:"name"`
	Color string        `json:"color"`
	Icon  string        `json:"icon,omitempty"`
	Bots  []FiledMember `json:"bots"`
}

type FiledMember struct {
	ID    string `json:"id"`
	Name  string `json:"name"`
	Group bool   `json:"group,omitempty"`
}

// Filed is Folders with the names of what is in each.
func (b *Bots) Filed() ([]FiledFolder, error) {
	folders, err := b.Folders()
	if err != nil {
		return nil, err
	}
	all, out := b.filable(), []FiledFolder{}
	for _, f := range folders {
		in := slices.DeleteFunc(slices.Clone(all), func(m FiledMember) bool { return !slices.Contains(f.Members, m.ID) })
		out = append(out, FiledFolder{f.Name, f.Color, f.Icon, in})
	}
	return out, nil
}

// filable is every bot and group that can be in a folder.
func (b *Bots) filable() []FiledMember {
	list, _ := b.List()
	var out []FiledMember
	named := map[string]string{}
	for _, x := range list {
		named[x.ID] = x.Name
		out = append(out, FiledMember{ID: x.ID, Name: x.Name})
	}
	for _, g := range b.Groups() {
		name := g.Name
		if name == "" {
			var in []string
			for _, m := range g.Members {
				if !m.Left {
					in = append(in, named[m.BotID])
				}
			}
			name = strings.Join(in, ", ")
		}
		out = append(out, FiledMember{ID: g.ID, Name: name, Group: true})
	}
	return out
}

// Listed are the ids of the bots and groups who names, each by its id or its name.
func (b *Bots) Listed(who []string) ([]string, error) {
	all, out := b.filable(), []string{}
	for _, to := range who {
		found := calledBy(to, all, func(m FiledMember) (string, string) { return m.ID, m.Name })
		switch len(found) {
		case 0:
			return nil, &orch.Failure{Code: orch.CodeNotFound, Message: "There is no bot or group " + to + ". bot_list shows the bots"}
		case 1:
			out = append(out, found[0].ID)
		default:
			return nil, &orch.Failure{Code: orch.CodeInvalid, Message: "More than one bot or group is named " + to + ". Use its id"}
		}
	}
	return out, nil
}

// unfile takes the deleted bot or group id out of its folder; mu is held.
func (b *Bots) unfile(id string) error {
	r, err := b.db.Exec(`DELETE FROM zoes_bot_folder_members WHERE member = ?`, id)
	if err != nil {
		return err
	}
	if n, _ := r.RowsAffected(); n == 0 {
		return nil
	}
	return b.foldersChanged()
}
