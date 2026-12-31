package proto

import "strings"

// MaxGroup is the most bots a group has.
const MaxGroup = 8

const (
	// MaxFacts is how many facts a group remembers, and MaxFact how long each is, in characters.
	MaxFacts = 32
	MaxFact  = 500
)

// BotGroup is a chat of the user with several bots, in creation order in groups.list.
type BotGroup struct {
	ID string `json:"id"`
	// Name is "" for a group that goes by its members' names.
	Name    string `json:"name,omitempty"`
	Purpose string `json:"purpose,omitempty"`
	// Lead is the bot that answers what is for no other; "" once every member has left.
	Lead string `json:"lead,omitempty"`
	// Notify has the user told when a bot answers them or needs them.
	Notify    bool          `json:"notify,omitempty"`
	CreatedAt int64         `json:"createdAt"` // unix ms
	Members   []GroupMember `json:"members"`
}

// GroupMember is a bot of a group, or one that left, with the name and the face it had then.
type GroupMember struct {
	BotID string `json:"botId"`
	// AgentID is its session in the group; "" while it has none.
	AgentID string `json:"agentId,omitempty"`
	// LimitedUntil is Bot.LimitedUntil for that session.
	LimitedUntil int64  `json:"limitedUntil,omitempty"`
	Left         bool   `json:"left,omitempty"`
	Name         string `json:"name,omitempty"`
	Shape        string `json:"shape,omitempty"`
	Color        string `json:"color,omitempty"`
}

// GroupEdit is what groups.create and groups.update set; nil leaves a field as it is.
type GroupEdit struct {
	Name, Purpose, Lead *string
	Notify              *bool
	Bots                []string
}

// GroupVerb is what a groups.* message carries. ID is the group's, chosen by the client in groups.create.
type GroupVerb struct {
	ID   string
	Edit GroupEdit
	// MessageID is chosen by the client in groups.send, so that a retry says nothing twice.
	MessageID string
	Said      Said
	// Emoji is the user's reaction to MessageID, one of BotReactions; "" is none.
	Emoji  string
	Pinned bool
	Page   ChatPage
	// FactID is the fact that Text takes the place of; "" adds one, and an empty Text removes it.
	FactID, Text string
}

var groupVerbs = map[string]verbDecoder{
	"groups.create": groupVerb(func(f fields, g *GroupVerb) bool { return g.Edit.decode(f) && len(g.Edit.Bots) >= 2 }),
	"groups.update": groupVerb(func(f fields, g *GroupVerb) bool { return g.Edit.decode(f) }),
	"groups.delete": groupVerb(func(fields, *GroupVerb) bool { return true }),
	"groups.chat.get": groupVerb(func(f fields, g *GroupVerb) bool {
		return g.Page.decode(f)
	}),
	"groups.send": groupVerb(func(f fields, g *GroupVerb) bool {
		return f.get("messageId", &g.MessageID) && ValidLocalID(g.MessageID) && g.Said.decode(f)
	}),
	"groups.unsend": groupVerb(func(f fields, g *GroupVerb) bool { return f.text("messageId", &g.MessageID) }),
	"groups.pin": groupVerb(func(f fields, g *GroupVerb) bool {
		return f.text("messageId", &g.MessageID) && f.get("pinned", &g.Pinned)
	}),
	"groups.stop":      groupVerb(func(fields, *GroupVerb) bool { return true }),
	"groups.goOn":      groupVerb(func(fields, *GroupVerb) bool { return true }),
	"groups.steps.get": groupVerb(func(f fields, g *GroupVerb) bool { return f.text("messageId", &g.MessageID) }),
	"groups.facts.get": groupVerb(func(fields, *GroupVerb) bool { return true }),
	"groups.fact.set": groupVerb(func(f fields, g *GroupVerb) bool {
		return f.optionalString("factId", &g.FactID) && f.get("text", &g.Text) && (g.FactID != "" || strings.TrimSpace(g.Text) != "")
	}),
	"groups.react": groupVerb(func(f fields, g *GroupVerb) bool {
		return f.text("messageId", &g.MessageID) && f.get("emoji", &g.Emoji) && validReaction(g.Emoji)
	}),
}

func (e *GroupEdit) decode(f fields) bool {
	return f.optionalText("name", &e.Name) && f.optionalText("purpose", &e.Purpose) && (e.Purpose == nil || len(*e.Purpose) <= maxPurpose) &&
		f.optionalText("lead", &e.Lead) && f.optionalFlag("notify", &e.Notify) &&
		(!f.has("botIds") || f.get("botIds", &e.Bots) && len(e.Bots) > 0 && len(e.Bots) <= MaxGroup)
}

func groupVerb(decode func(fields, *GroupVerb) bool) verbDecoder {
	return func(f fields, m *ClientMessage) bool {
		m.Group = &GroupVerb{}
		return f.get("groupId", &m.Group.ID) && ValidLocalID(m.Group.ID) && decode(f, m.Group)
	}
}

// GroupList is every group, sent whole on hello and on each change.
type GroupList struct {
	Type   string     `json:"type"`
	Groups []BotGroup `json:"groups"`
}

func NewGroupList(groups []BotGroup) GroupList {
	if groups == nil {
		groups = []BotGroup{}
	}
	return GroupList{"groups.list", groups}
}

// GroupChat answers groups.chat.get, oldest message first.
type GroupChat struct {
	Type     string       `json:"type"`
	ID       string       `json:"id"`
	GroupID  string       `json:"groupId"`
	Messages []BotMessage `json:"messages"`
	// Older is whether there are messages before these.
	Older bool `json:"older"`
}

func NewGroupChat(id, group string, messages []BotMessage, older bool) GroupChat {
	if messages == nil {
		messages = []BotMessage{}
	}
	return GroupChat{"groups.chat", id, group, messages, older}
}

// GroupSaid is a message of a group added or changed.
type GroupSaid struct {
	Type    string     `json:"type"`
	GroupID string     `json:"groupId"`
	Message BotMessage `json:"message"`
}

func NewGroupSaid(group string, m BotMessage) GroupSaid { return GroupSaid{"groups.message", group, m} }

// GroupDoing is all that goes on in a group.
type GroupDoing struct {
	Type    string `json:"type"`
	GroupID string `json:"groupId"`
	// Choosing is while it is being worked out whom a message is for.
	Choosing bool       `json:"choosing,omitempty"`
	Bots     []SeatWork `json:"bots"`
}

// SeatWork is a bot of the group at work, or one that waits for its turn.
type SeatWork struct {
	BotID string `json:"botId"`
	Waits bool   `json:"waits,omitempty"`
	// Item is what it does now, as in bots.doing.
	Item *Item `json:"item,omitempty"`
}

func NewGroupDoing(group string, choosing bool, bots []SeatWork) GroupDoing {
	if bots == nil {
		bots = []SeatWork{}
	}
	return GroupDoing{"groups.doing", group, choosing, bots}
}

// GroupSteps answers groups.steps.get.
type GroupSteps struct {
	Type      string `json:"type"`
	ID        string `json:"id"`
	GroupID   string `json:"groupId"`
	MessageID string `json:"messageId"`
	Items     []Item `json:"items"`
}

func NewGroupSteps(id, group, message string, items []Item) GroupSteps {
	if items == nil {
		items = []Item{}
	}
	return GroupSteps{"groups.steps", id, group, message, items}
}

// GroupFact is something the user settled in a group, which every bot in it is told.
type GroupFact struct {
	ID   string `json:"id"`
	Text string `json:"text"`
	// By is FromUser, or the bot that wrote it down.
	By string `json:"by"`
	// MessageID is the user's message it is from; "" for one they wrote in the group's memory themselves.
	MessageID string `json:"messageId,omitempty"`
	At        int64  `json:"at"` // unix ms
}

// GroupFacts answers groups.facts.get, oldest first.
type GroupFacts struct {
	Type    string      `json:"type"`
	ID      string      `json:"id"`
	GroupID string      `json:"groupId"`
	Facts   []GroupFact `json:"facts"`
}

func NewGroupFacts(id, group string, facts []GroupFact) GroupFacts {
	if facts == nil {
		facts = []GroupFact{}
	}
	return GroupFacts{"groups.facts", id, group, facts}
}

// GroupFactsChanged says that a group's facts changed, so a client showing them asks again.
type GroupFactsChanged struct {
	Type    string `json:"type"`
	GroupID string `json:"groupId"`
}

func NewGroupFactsChanged(group string) GroupFactsChanged {
	return GroupFactsChanged{"groups.facts.changed", group}
}
