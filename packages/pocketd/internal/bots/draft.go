package bots

import (
	"cmp"
	"fmt"
	"log"
	"maps"
	"slices"
	"strings"

	"pocketd/internal/names"
	"pocketd/internal/orch"
	"pocketd/internal/proto"
)

// Wanted is what a bot would make of the bot Bot, an id or a name, or of a new one for "". What is nil stays
// as it is, and in a new bot as the asking one has it.
type Wanted struct {
	Bot                                                     string
	Name, Purpose, Project, Provider, Model, Effort, Access *string
}

// botColors are names the clients give a mascot's colour. One they don't know is drawn as their usual one.
var botColors = []string{"green", "blue", "orange", "pink", "teal", "red", "amber", "purple", "brown"}

// Draft is the whole of what w, asked by the bot by, comes to. Nothing in it lets a bot do more than by may: text from
// someone else could have asked for it.
func (b *Bots) Draft(by string, w Wanted) (proto.BotDraft, error) {
	none := proto.BotDraft{}
	refuse := func(code, format string, a ...any) (proto.BotDraft, error) {
		return none, &orch.Failure{Code: code, Message: fmt.Sprintf(format, a...)}
	}
	x, ok := b.Get(by)
	if !ok {
		return none, ErrUnknown
	}
	list, _ := b.List()
	d := proto.BotDraft{Project: x.Project, Provider: x.Provider, Model: x.Model, Effort: x.Effort, Access: x.Access}
	if !slices.Contains(proto.PhoneAccesses, d.Access) {
		d.Access = "ask"
	}
	longest := proto.MaxPurpose
	if w.Bot == "" {
		d.BotID, d.Color = newID("bot_"), botColors[len(list)%len(botColors)]
	} else {
		y, err := b.named(w.Bot)
		if err != nil {
			return none, err
		}
		if orch.Broader(y.Access, x.Access) {
			return refuse(orch.CodeForbidden, "%s may do more than you, so you can't change it. Tell the user, who can do it in its settings", y.Name)
		}
		if d, err = b.asItIs(y); err != nil {
			return none, err
		}
		was := d
		d.Was, longest = &was, proto.MaxSoul
	}
	provider := d.Provider
	set(&d.Provider, w.Provider)
	if d.Provider != provider {
		// They name the other agent's.
		d.Model, d.Effort = "", ""
	}
	set(&d.Name, w.Name)
	set(&d.Purpose, w.Purpose)
	set(&d.Project, w.Project)
	set(&d.Model, w.Model)
	set(&d.Effort, w.Effort)
	set(&d.Access, w.Access)
	d.Name, d.Purpose = names.Clip(d.Name), strings.TrimSpace(d.Purpose)
	taken := func(y proto.Bot) bool { return y.ID != d.BotID && strings.EqualFold(y.Name, d.Name) }
	switch {
	case d.Name == "":
		return none, ErrNoName
	case (d.Was == nil || d.Name != d.Was.Name) && slices.ContainsFunc(list, taken):
		return refuse(proto.CodeBotInvalid, "There is a bot named %s already", d.Name)
	case len(d.Purpose) > longest:
		return refuse(proto.CodeBotInvalid, "purpose can't be longer than %d bytes", longest)
	case !Runs(d.Provider):
		return refuse(proto.CodeBotInvalid, "agent is one of %s", strings.Join(slices.Sorted(maps.Keys(adapters)), ", "))
	case !slices.Contains(proto.PhoneAccesses, d.Access):
		return refuse(proto.CodeBotInvalid, "access is one of %s", strings.Join(proto.PhoneAccesses, ", "))
	case orch.Broader(d.Access, x.Access):
		return refuse(orch.CodeForbidden, "You run with %s access, so you can't give a bot %s. Only the user can, in its settings", cmp.Or(x.Access, "ask"), d.Access)
	}
	if d.Project, ok = b.projectNamed(d.Project); !ok {
		return refuse(proto.CodeBotInvalid, "There is no such project. bot_read shows them")
	}
	if d.Was != nil && d.Same(*d.Was) {
		return refuse(orch.CodeInvalid, "Nothing would change. bot_read shows how it is now")
	}
	return d, nil
}

// Widens is whether d changes a bot to reach more than it does, which the user has to agree to.
func Widens(d proto.BotDraft) bool {
	return d.Was != nil && (orch.Broader(d.Access, d.Was.Access) || d.Project != d.Was.Project)
}

// Drafted says in the chat of the bot by that it made or changed d.
func (b *Bots) Drafted(by string, d proto.BotDraft) {
	m := proto.BotMessage{ID: newID("bm_"), From: proto.FromBot, Kind: proto.SaysMade, Text: d.Purpose, PeerID: d.BotID, Title: d.Name}
	if d.Was != nil {
		m.Kind, m.Text = proto.SaysChanged, d.Changes()
	}
	if err := b.put(mainOf(by), m); err != nil {
		log.Printf("bot %s: saying it set up %s: %v", by, d.BotID, err)
	}
}

// asItIs is y as it is set, with its whole soul as its purpose.
func (b *Bots) asItIs(y proto.Bot) (proto.BotDraft, error) {
	soul, _, err := b.Memory(y.ID)
	return proto.BotDraft{BotID: y.ID, Name: y.Name, Purpose: strings.TrimSpace(soul), Project: y.Project, Provider: y.Provider, Model: y.Model, Effort: y.Effort,
		Access: y.Access, Shape: y.Shape, Color: y.Color}, err
}

// AsItIs is the bot to, an id or a name, or the bot by itself for "".
func (b *Bots) AsItIs(by, to string) (proto.BotDraft, error) {
	y, err := b.named(cmp.Or(to, by))
	if err != nil {
		return proto.BotDraft{}, err
	}
	return b.asItIs(y)
}

// projectNamed is the path of the project to, a path or a name that only one has; "" is none.
func (b *Bots) projectNamed(to string) (string, bool) {
	f := b.files()
	if to == "" || slices.Contains(f.Projects, to) {
		return to, true
	}
	named := slices.DeleteFunc(slices.Clone(f.Projects), func(path string) bool { return !strings.EqualFold(f.Name(path), to) })
	if len(named) != 1 {
		return "", false
	}
	return named[0], true
}

// Projects are the paths a bot can work on.
func (b *Bots) Projects() []string { return b.files().Projects }

// calledBy are those of all that to, an id or a name with or without its @, calls.
func calledBy[T any](to string, all []T, called func(T) (id, name string)) []T {
	to = strings.TrimPrefix(strings.TrimSpace(to), "@")
	return slices.DeleteFunc(slices.Clone(all), func(x T) bool {
		id, name := called(x)
		return id != to && !strings.EqualFold(name, to)
	})
}

// named is the bot to, an id or a name.
func (b *Bots) named(to string) (proto.Bot, error) {
	list, _ := b.List()
	named := calledBy(to, list, func(y proto.Bot) (string, string) { return y.ID, y.Name })
	switch len(named) {
	case 0:
		return proto.Bot{}, &orch.Failure{Code: orch.CodeNotFound, Message: "There is no such bot. bot_list shows them"}
	case 1:
		return named[0], nil
	}
	return proto.Bot{}, &orch.Failure{Code: orch.CodeInvalid, Message: "More than one bot has that name. Use the id bot_list gives"}
}
