package proto

import (
	"path/filepath"
	"slices"
	"strings"
)

// CapBots gates the bots.* messages, and every session and automation of a bot. An earlier bot feature had v1 and v2.
const CapBots = "bots.v3"

// What a bots.* message, or a prompt, close or move of a bot's session, can be refused with.
const (
	CodeUnknownBot       = "unknown_bot"
	CodeUnknownBotThread = "unknown_bot_thread"
	// CodeBotInvalid is a name, agent, model or access no bot can have.
	CodeBotInvalid = "bot_invalid"
	CodeBotPaused  = "bot_paused"
	// CodeBotChat is a main chat asked to close or move; it stays until bots.delete.
	CodeBotChat   = "bot_chat"
	CodeBotMemory = "bot_memory"
	// CodeBotUnsent is a message its session didn't take.
	CodeBotUnsent    = "bot_unsent"
	CodeUnknownGroup = "unknown_group"
	CodeGroupInvalid = "group_invalid"
)

func AboutBots(code string) bool {
	return slices.Contains([]string{CodeUnknownBot, CodeUnknownBotThread, CodeBotInvalid, CodeBotPaused, CodeBotChat, CodeBotMemory, CodeBotUnsent, CodeUnknownGroup, CodeGroupInvalid}, code)
}

const (
	maxPurpose = 8 << 10
	maxLook    = 32
	// MaxSoul and MaxMemoryLine bound what a client or a bot writes.
	MaxSoul       = 24 << 10
	MaxMemoryLine = 1 << 10
	// MaxFirstSoul leaves room for the title that a bot's name becomes.
	MaxFirstSoul = MaxSoul - 1<<10
)

// Bot is a teammate with one lasting main chat, in creation order in bots.list.
type Bot struct {
	ID   string `json:"id"`
	Name string `json:"name"`
	// Project is the path of the one it works on; "" for none.
	Project  string `json:"project,omitempty"`
	Provider string `json:"provider"`
	Model    string `json:"model,omitempty"`
	Effort   string `json:"effort,omitempty"`
	Access   string `json:"access"`
	// AgentID is its main chat; "" until that has started.
	AgentID string `json:"agentId,omitempty"`
	// What is written to a paused bot waits, and its automations are skipped.
	Paused bool `json:"paused,omitempty"`
	// LimitedUntil is when its main chat, whose turn the account's usage limit ended, goes on by itself, unix ms.
	LimitedUntil int64 `json:"limitedUntil,omitempty"`
	// NotifyNeeds and NotifyDone are when the user is told about its threads: one needs them, one is done.
	NotifyNeeds bool `json:"notifyNeeds,omitempty"`
	NotifyDone  bool `json:"notifyDone,omitempty"`
	// Queue has what the user writes while the bot works wait for the turn's end. Without it, that joins the turn.
	Queue bool `json:"queue,omitempty"`
	// Shape and Color are how its mascot looks, by the clients' own names; "" is their default.
	Shape string `json:"shape,omitempty"`
	Color string `json:"color,omitempty"`
	// Tidy is how often it tidies its memory, one of TidyChoices.
	Tidy string `json:"tidy"`
	// FollowUps has it pick up what the user promises and waits for, and bring it up.
	FollowUps bool `json:"followUps,omitempty"`
	// CheckIn has it look around during the day for what needs the user. CheckedAt is when it last did, unix ms.
	CheckIn   bool  `json:"checkIn,omitempty"`
	CheckedAt int64 `json:"checkedAt,omitempty"`
}

// How often a bot tidies its memory.
const (
	TidyNight = "night"
	TidyWeek  = "week"
	TidyOff   = "off"
)

var TidyChoices = []string{TidyNight, TidyWeek, TidyOff}

// NewBot is what bots.create asks for. Purpose becomes the bot's first soul, under its name unless it has a title of
// its own. GreetIn is the language, as a BCP 47 tag, the bot greets its user in; one made without it waits to be spoken to.
type NewBot struct {
	Name, Purpose, Project, Provider, Model, Effort, Access, Shape, Color, GreetIn string
	// Template is the BotTemplate whose automations it gets, switched off.
	Template string
	// Folder is the one its memory comes from, for as long as that has the Digest of the BotFolder the user saw.
	Folder, Digest string
}

// BotCopy is what bots.duplicate asks for: a bot as From is, with a name and looks of its own.
type BotCopy struct {
	From, Name, Shape, Color, GreetIn string
	// Memory has it remember what From does.
	Memory bool
}

// BotEdit is what bots.update changes; nil leaves a field as it is.
type BotEdit struct {
	Name, Project, Provider, Model, Effort, Access, Tidy *string
	NotifyNeeds, NotifyDone, Queue, FollowUps, CheckIn   *bool
}

// BotVerb is what a bots.* message carries. ID is the bot's, chosen by the client in bots.create so that a retry
// makes no second bot.
type BotVerb struct {
	ID   string
	New  NewBot
	Copy BotCopy
	// Path is the folder bots.folder.read looks in.
	Path   string
	Edit   BotEdit
	Paused bool
	// Text is the soul, or a memory line; an empty line forgets LineID.
	Text, LineID string
	// ThreadID is the thread a message is about; "" is the main chat.
	ThreadID, Title string
	Done            bool
	// MessageID is chosen by the client in bots.send, so that a retry says nothing twice.
	MessageID string
	Said      Said
	// Emoji is the user's reaction to MessageID, one of BotReactions; "" is none.
	Emoji  string
	Pinned bool
	Page   ChatPage
	// TidyID is the night bots.tidy.undo takes back.
	TidyID string
	// FollowUpID is the follow-up that State is for, until Until, unix ms, for an open one.
	FollowUpID, State string
	Until             int64
}

var botVerbs = map[string]verbDecoder{
	"bots.create": botVerb(func(f fields, b *BotVerb) bool {
		n := &b.New
		return f.text("name", &n.Name) && f.optionalString("purpose", &n.Purpose) && len(n.Purpose) <= MaxFirstSoul &&
			f.optionalString("project", &n.Project) && f.text("provider", &n.Provider) && f.optionalString("model", &n.Model) &&
			f.optionalString("effort", &n.Effort) && f.get("access", &n.Access) && slices.Contains(PhoneAccesses, n.Access) &&
			f.optionalString("shape", &n.Shape) && len(n.Shape) <= maxLook && f.optionalString("color", &n.Color) && len(n.Color) <= maxLook &&
			f.optionalString("greetIn", &n.GreetIn) && len(n.GreetIn) <= maxLook &&
			f.optionalString("template", &n.Template) && f.optionalString("folder", &n.Folder) && f.optionalString("digest", &n.Digest) &&
			(n.Folder == "" || filepath.IsAbs(n.Folder) && n.Digest != "")
	}),
	"bots.duplicate": botVerb(func(f fields, b *BotVerb) bool {
		c := &b.Copy
		return f.text("from", &c.From) && f.text("name", &c.Name) && f.optionalString("shape", &c.Shape) && len(c.Shape) <= maxLook &&
			f.optionalString("color", &c.Color) && len(c.Color) <= maxLook && f.optionalString("greetIn", &c.GreetIn) && len(c.GreetIn) <= maxLook &&
			(!f.has("memory") || f.get("memory", &c.Memory))
	}),
	"bots.folder.read": func(f fields, m *ClientMessage) bool {
		m.Bot = &BotVerb{}
		return f.get("path", &m.Bot.Path) && filepath.IsAbs(m.Bot.Path)
	},
	"bots.thread.start": botVerb(func(f fields, b *BotVerb) bool {
		return f.get("threadId", &b.ThreadID) && ValidLocalID(b.ThreadID) && f.text("title", &b.Title) && len(b.Title) <= MaxSoul
	}),
	"bots.update": botVerb(func(f fields, b *BotVerb) bool {
		e := &b.Edit
		return f.optionalText("name", &e.Name) && (e.Name == nil || *e.Name != "") && f.optionalText("project", &e.Project) &&
			f.optionalText("provider", &e.Provider) && f.optionalText("model", &e.Model) && f.optionalText("effort", &e.Effort) &&
			f.optionalText("access", &e.Access) && (e.Access == nil || slices.Contains(PhoneAccesses, *e.Access)) &&
			f.optionalFlag("notifyNeeds", &e.NotifyNeeds) && f.optionalFlag("notifyDone", &e.NotifyDone) && f.optionalFlag("queue", &e.Queue) &&
			f.optionalText("tidy", &e.Tidy) && (e.Tidy == nil || slices.Contains(TidyChoices, *e.Tidy)) &&
			f.optionalFlag("followUps", &e.FollowUps) && f.optionalFlag("checkIn", &e.CheckIn)
	}),
	"bots.pause":      botVerb(func(f fields, b *BotVerb) bool { return f.get("paused", &b.Paused) }),
	"bots.delete":     botVerb(func(fields, *BotVerb) bool { return true }),
	"bots.memory.get": botVerb(func(fields, *BotVerb) bool { return true }),
	"bots.soul.set": botVerb(func(f fields, b *BotVerb) bool {
		return f.get("text", &b.Text) && len(b.Text) <= MaxSoul
	}),
	"bots.memory.set": botVerb(func(f fields, b *BotVerb) bool {
		return f.optionalString("lineId", &b.LineID) && f.get("text", &b.Text) && len(b.Text) <= MaxMemoryLine &&
			(b.Text != "" || b.LineID != "")
	}),
	"bots.memory.tidy": botVerb(func(fields, *BotVerb) bool { return true }),
	"bots.tidy.undo":   botVerb(func(f fields, b *BotVerb) bool { return f.text("tidyId", &b.TidyID) }),
	"bots.followup.set": botVerb(func(f fields, b *BotVerb) bool {
		return f.text("followUpId", &b.FollowUpID) && f.get("state", &b.State) && slices.Contains(FollowUpStates, b.State) &&
			(!f.has("until") || f.get("until", &b.Until) && b.State == FollowUpOpen)
	}),
	"bots.memory.undo": botVerb(func(f fields, b *BotVerb) bool { return f.text("lineId", &b.LineID) }),
	"bots.thread.done": botVerb(func(f fields, b *BotVerb) bool {
		return f.text("threadId", &b.ThreadID) && f.get("done", &b.Done)
	}),
	"bots.thread.rename": botVerb(func(f fields, b *BotVerb) bool {
		return f.text("threadId", &b.ThreadID) && f.text("title", &b.Title)
	}),
	"bots.thread.delete": botVerb(func(f fields, b *BotVerb) bool { return f.text("threadId", &b.ThreadID) }),
	"bots.chat.get": botVerb(func(f fields, b *BotVerb) bool {
		return f.optionalString("threadId", &b.ThreadID) && b.Page.decode(f)
	}),
	"bots.send": botVerb(func(f fields, b *BotVerb) bool {
		return f.optionalString("threadId", &b.ThreadID) && f.get("messageId", &b.MessageID) && ValidLocalID(b.MessageID) && b.Said.decode(f)
	}),
	"bots.unsend": botVerb(func(f fields, b *BotVerb) bool { return f.text("messageId", &b.MessageID) }),
	"bots.pin": botVerb(func(f fields, b *BotVerb) bool {
		return f.text("messageId", &b.MessageID) && f.get("pinned", &b.Pinned)
	}),
	"bots.stop":      botVerb(func(f fields, b *BotVerb) bool { return f.optionalString("threadId", &b.ThreadID) }),
	"bots.goOn":      botVerb(func(f fields, b *BotVerb) bool { return f.optionalString("threadId", &b.ThreadID) }),
	"bots.steps.get": botVerb(func(f fields, b *BotVerb) bool { return f.text("messageId", &b.MessageID) }),
	"bots.react": botVerb(func(f fields, b *BotVerb) bool {
		return f.text("messageId", &b.MessageID) && f.get("emoji", &b.Emoji) && validReaction(b.Emoji)
	}),
}

// MaxSaidImages is the most images a message to a bot has.
const MaxSaidImages = 10

// Said is what the user writes to a bot or a group.
type Said struct {
	Text string
	// Images are paths in pocketd's attachments folder.
	Images []string
	// ReplyTo is the message of the same chat it answers.
	ReplyTo string
}

func (s *Said) decode(f fields) bool {
	return f.optionalString("text", &s.Text) && (!f.has("images") || f.get("images", &s.Images)) && len(s.Images) <= MaxSaidImages &&
		f.optionalString("replyTo", &s.ReplyTo) && (strings.TrimSpace(s.Text) != "" || len(s.Images) > 0)
}

// ChatPage is which messages of a chat are asked for: the last Limit before the message Before, 0 for the newest.
type ChatPage struct {
	// Words leaves out the messages without them, in any case, and Pinned those the user hasn't pinned.
	Words  string
	Pinned bool
	Before int64
	Limit  int
}

func (p *ChatPage) decode(f fields) bool {
	return f.optionalString("words", &p.Words) && (!f.has("pinned") || f.get("pinned", &p.Pinned)) &&
		(!f.has("before") || f.get("before", &p.Before)) && f.optionalInt("limit", &p.Limit, 1, 200)
}

func botVerb(decode func(fields, *BotVerb) bool) verbDecoder {
	return func(f fields, m *ClientMessage) bool {
		m.Bot = &BotVerb{}
		return f.get("botId", &m.Bot.ID) && ValidLocalID(m.Bot.ID) && decode(f, m.Bot)
	}
}

// optionalText leaves dst nil when key is absent.
func (f fields) optionalText(key string, dst **string) bool {
	if !f.has(key) {
		return true
	}
	*dst = new(string)
	return f.get(key, *dst)
}

// BotThread is one piece of a bot's work, with its own chat, session and worktree.
type BotThread struct {
	ID    string `json:"id"`
	BotID string `json:"botId"`
	// AgentID is the session that runs it; "" until that has started.
	AgentID string `json:"agentId,omitempty"`
	// LimitedUntil is Bot.LimitedUntil for that session.
	LimitedUntil int64 `json:"limitedUntil,omitempty"`
	// Error is why it never started; it has no session then.
	Error string `json:"error,omitempty"`
	// GroupID is the group it was started from; "" for the main chat.
	GroupID   string `json:"groupId,omitempty"`
	Title     string `json:"title"`
	Done      bool   `json:"done,omitempty"`
	CreatedAt int64  `json:"createdAt"` // unix ms
}

// BotList is every bot and thread, sent whole on hello and on each change.
type BotList struct {
	Type    string      `json:"type"`
	Bots    []Bot       `json:"bots"`
	Threads []BotThread `json:"threads"`
}

func NewBotList(bots []Bot, threads []BotThread) BotList {
	if bots == nil {
		bots = []Bot{}
	}
	if threads == nil {
		threads = []BotThread{}
	}
	return BotList{"bots.list", bots, threads}
}

// Who wrote a BotMessage.
const (
	FromUser = "user"
	// FromBot is the agent of the chat the message is in.
	FromBot = "bot"
	// FromMain is the main chat, writing in a thread; FromThread another thread.
	FromMain       = "main"
	FromThread     = "thread"
	FromAutomation = "automation"
	// FromTeammate is the bot PeerID.
	FromTeammate = "teammate"
)

// What a BotMessage is.
const (
	SaysText = "text"
	// SaysThreads shows the threads ThreadIDs that the bot started in one turn.
	SaysThreads = "threads"
	// SaysPassed says the bot passed Text on to the thread in ThreadIDs, or to the bot PeerID.
	SaysPassed = "passed"
	SaysAsk    = "ask"
	// SaysEnded says a thread's work, or a teammate's, ended without an answer, for the reason in Error.
	SaysEnded = "ended"
	// SaysAnswer is what a teammate answered, and SaysWaits says that it waits for the user, in its own chat.
	SaysAnswer = "answer"
	SaysWaits  = "waits"
)

// BotMessage is one message of a bot's main chat or of a thread. One added again with the same id changed.
type BotMessage struct {
	ID  string `json:"id"`
	Seq int64  `json:"seq"`
	// ThreadID is the thread it was said in; "" is the main chat.
	ThreadID string `json:"threadId,omitempty"`
	// Main is a thread's message that the main chat shows too: its brief, on its card, its answers, asks and end.
	Main bool   `json:"main,omitempty"`
	From string `json:"from"`
	Kind string `json:"kind"`
	// Title names the automation a message is from, or the bot PeerID, as it was called then.
	Title string `json:"title,omitempty"`
	Text  string `json:"text,omitempty"`
	At    int64  `json:"at"` // unix ms
	// ThreadIDs are the threads it is about.
	ThreadIDs []string `json:"threadIds,omitempty"`
	// PeerID is the bot on the other side of a message between two bots, which may be gone.
	PeerID string `json:"peerId,omitempty"`
	// Steps is how many tool calls came before it, which bots.steps.get returns.
	Steps int `json:"steps,omitempty"`
	// Told is a thread's answer that the main chat was told of, or the bot's that PeerID was.
	Told bool `json:"told,omitempty"`
	// Unsent is a user's message the bot didn't get, for the reason in Error.
	Unsent bool   `json:"unsent,omitempty"`
	Error  string `json:"error,omitempty"`
	// Queued is a user's message that waits for the turn under way to end.
	Queued bool `json:"queued,omitempty"`
	// Ask is an ask's question or permission, open until Closed.
	Ask *PermissionRequest `json:"ask,omitempty"`
	// Late is a question the bot went on without an answer to. It still takes one.
	Late   bool       `json:"late,omitempty"`
	Closed bool       `json:"closed,omitempty"`
	Answer *BotAnswer `json:"answer,omitempty"`
	// Author is the bot that said it in a group, and To the bots there it is for.
	Author string   `json:"author,omitempty"`
	To     []string `json:"to,omitempty"`
	// Under is the message of the group in which a bot asked for what this is part of: it was said to that bot.
	Under string `json:"under,omitempty"`
	// Reactions are at most one of each author.
	Reactions []BotReaction `json:"reactions,omitempty"`
	// Images are the paths of those the user sent with it.
	Images []string `json:"images,omitempty"`
	// Reply is the message the user answers with it.
	Reply *BotQuote `json:"reply,omitempty"`
	// PinnedAt is when the user pinned it, unix ms; 0 is not pinned.
	PinnedAt int64 `json:"pinnedAt,omitempty"`
}

// BotQuote is what a message was when it was answered.
type BotQuote struct {
	ID string `json:"id"`
	// By is FromUser, or a bot's id.
	By string `json:"by"`
	// Text is its start.
	Text string `json:"text,omitempty"`
	// Image is the path of its first image.
	Image string `json:"image,omitempty"`
}

// BotWaiting is a message of the user's that its bot or group gets once it is resumed. It is in no chat until then.
type BotWaiting struct {
	ID string `json:"id"`
	// ChatID is the bot whose main chat it is for, or the thread or the group.
	ChatID string    `json:"chatId"`
	Text   string    `json:"text,omitempty"`
	Images []string  `json:"images,omitempty"`
	Reply  *BotQuote `json:"reply,omitempty"`
	At     int64     `json:"at"` // unix ms
}

// BotWaitings is every message that waits, in the order written, sent whole on hello and on each change.
type BotWaitings struct {
	Type     string       `json:"type"`
	Messages []BotWaiting `json:"messages"`
}

func NewBotWaitings(messages []BotWaiting) BotWaitings {
	if messages == nil {
		messages = []BotWaiting{}
	}
	return BotWaitings{"bots.waiting", messages}
}

// BotReactions are the emoji a message can be given.
var BotReactions = []string{"👍", "👎", "❤️", "😂", "🎉", "😮", "🔥", "👏", "🙏", "🤔", "👀", "✅", "🚀", "💯"}

func validReaction(emoji string) bool { return emoji == "" || slices.Contains(BotReactions, emoji) }

// BotReaction is an emoji on a message. By is FromUser, or a bot's id.
type BotReaction struct {
	Emoji string `json:"emoji"`
	By    string `json:"by"`
	At    int64  `json:"at"` // unix ms
	// Heard says the bot was told of the user's.
	Heard bool `json:"heard,omitempty"`
}

// BotAnswer is how the user answered an ask; none on a closed one is an ask that went away.
type BotAnswer struct {
	Decision string            `json:"decision"`
	Option   string            `json:"option,omitempty"`
	Message  string            `json:"message,omitempty"`
	Answers  map[string]string `json:"answers,omitempty"`
	At       int64             `json:"at,omitempty"` // unix ms
}

// BotChat answers bots.chat.get, oldest message first.
type BotChat struct {
	Type     string       `json:"type"`
	ID       string       `json:"id"`
	BotID    string       `json:"botId"`
	ThreadID string       `json:"threadId,omitempty"`
	Messages []BotMessage `json:"messages"`
	// Older is whether there are messages before these.
	Older bool `json:"older"`
}

func NewBotChat(id, bot, thread string, messages []BotMessage, older bool) BotChat {
	if messages == nil {
		messages = []BotMessage{}
	}
	return BotChat{"bots.chat", id, bot, thread, messages, older}
}

// BotSaid is a message added or changed.
type BotSaid struct {
	Type    string     `json:"type"`
	BotID   string     `json:"botId"`
	Message BotMessage `json:"message"`
}

func NewBotSaid(bot string, m BotMessage) BotSaid { return BotSaid{"bots.message", bot, m} }

// BotDoing is what the bot's thread, or its main chat for "", does now: its latest thought, or the tool call it runs
// without what that writes and prints. No item is nothing that has a name.
type BotDoing struct {
	Type     string `json:"type"`
	BotID    string `json:"botId"`
	ThreadID string `json:"threadId,omitempty"`
	Item     *Item  `json:"item,omitempty"`
}

func NewBotDoing(bot, thread string, it *Item) BotDoing {
	return BotDoing{"bots.doing", bot, thread, it}
}

// BotSteps answers bots.steps.get.
type BotSteps struct {
	Type      string `json:"type"`
	ID        string `json:"id"`
	BotID     string `json:"botId"`
	MessageID string `json:"messageId"`
	Items     []Item `json:"items"`
}

func NewBotSteps(id, bot, message string, items []Item) BotSteps {
	if items == nil {
		items = []Item{}
	}
	return BotSteps{"bots.steps", id, bot, message, items}
}

// BotTemplate is a bot Zoes offers to start from. Its words are English; clients translate Name and Line.
type BotTemplate struct {
	ID   string `json:"id"`
	Name string `json:"name"`
	// Line says what it is for.
	Line string `json:"line"`
	Soul string `json:"soul"`
	// Automations are those it starts with, switched off.
	Automations []TemplateAutomation `json:"automations"`
}

type TemplateAutomation struct {
	Name     string   `json:"name"`
	Prompt   string   `json:"prompt"`
	Schedule Schedule `json:"schedule"`
}

// BotTemplates is every template, sent on hello.
type BotTemplates struct {
	Type      string        `json:"type"`
	Templates []BotTemplate `json:"templates"`
}

func NewBotTemplates(templates []BotTemplate) BotTemplates {
	return BotTemplates{"bots.templates", templates}
}

// Why something in a folder is left out.
const (
	// LeftUnread is no part of a bot that Zoes reads.
	LeftUnread = "unread"
	// LeftLink is a link, which isn't followed.
	LeftLink = "link"
	LeftBig  = "big"
	// LeftKey is a line that looks like a key or a password.
	LeftKey = "key"
	// LeftLong is the rest of a soul, from Line on.
	LeftLong = "long"
)

// LeftOut is a file or, with Line, a line of one that isn't taken from a folder.
type LeftOut struct {
	Name string `json:"name"`
	Line int    `json:"line,omitempty"`
	Why  string `json:"why"`
}

// BotFolder answers bots.folder.read with what a bot made from the folder would have. Moved of its lines go to a note,
// as the memory has no room for them.
type BotFolder struct {
	Type    string    `json:"type"`
	ID      string    `json:"id"`
	Soul    string    `json:"soul"`
	Lines   int       `json:"lines"`
	Notes   int       `json:"notes"`
	Moved   int       `json:"moved,omitempty"`
	LeftOut []LeftOut `json:"leftOut"`
	// Unnamed is how many more were left out than LeftOut names.
	Unnamed int `json:"unnamed,omitempty"`
	// Digest is what bots.create gives back, so that a bot is only made of what the user saw.
	Digest string `json:"digest"`
}

func NewBotFolder(id, soul string, lines, notes, moved int, leftOut []LeftOut, unnamed int, digest string) BotFolder {
	if leftOut == nil {
		leftOut = []LeftOut{}
	}
	return BotFolder{"bots.folder", id, soul, lines, notes, moved, leftOut, unnamed, digest}
}

// BotCreated answers bots.create and bots.duplicate once the bot's main chat runs.
type BotCreated struct {
	Type    string `json:"type"`
	ID      string `json:"id"`
	BotID   string `json:"botId"`
	AgentID string `json:"agentId"`
}

func NewBotCreated(id, bot, agent string) BotCreated {
	return BotCreated{"bots.created", id, bot, agent}
}

// MemoryLine is one thing a bot remembers. Its id is its text's, so it holds when the file is edited by hand.
type MemoryLine struct {
	ID   string `json:"id"`
	Text string `json:"text"`
	// By is who wrote it, "user" or "bot"; "" when the file was edited by hand.
	By string `json:"by,omitempty"`
	// AgentID is the session it was written in.
	AgentID string `json:"agentId,omitempty"`
	At      int64  `json:"at,omitempty"` // unix ms
}

// BotMemory answers bots.memory.get.
type BotMemory struct {
	Type  string       `json:"type"`
	ID    string       `json:"id"`
	BotID string       `json:"botId"`
	Soul  string       `json:"soul"`
	Lines []MemoryLine `json:"lines"`
	// Tidies are the last times that changed the memory, newest first.
	Tidies []BotTidy `json:"tidies"`
}

func NewBotMemory(id, bot, soul string, lines []MemoryLine, tidies []BotTidy) BotMemory {
	if lines == nil {
		lines = []MemoryLine{}
	}
	if tidies == nil {
		tidies = []BotTidy{}
	}
	return BotMemory{"bots.memory", id, bot, soul, lines, tidies}
}

// BotTidy is what tidying the memory changed in one go. Undone says that was taken back.
type BotTidy struct {
	ID      string       `json:"id"`
	At      int64        `json:"at"` // unix ms
	Changes []TidyChange `json:"changes"`
	Undone  bool         `json:"undone,omitempty"`
}

// What happened to a memory line.
const (
	// LineMerged went, as the line Into says the same.
	LineMerged = "merged"
	// LineFiled moved to the note on the topic Into.
	LineFiled = "filed"
	// LineRetired no longer holds, and moved to the archive.
	LineRetired = "retired"
	LineAdded   = "added"
)

type TidyChange struct {
	Kind string `json:"kind"`
	Text string `json:"text"`
	Into string `json:"into,omitempty"`
}

// What a FollowUp is about.
const (
	FollowPromise = "promise"
	FollowWaiting = "waiting"
	FollowGoal    = "goal"
	// FollowReminder is one the user asked for.
	FollowReminder = "reminder"
)

var FollowUpKinds = []string{FollowPromise, FollowWaiting, FollowGoal, FollowReminder}

const (
	FollowUpOpen      = "open"
	FollowUpDone      = "done"
	FollowUpDismissed = "dismissed"
)

var FollowUpStates = []string{FollowUpOpen, FollowUpDone, FollowUpDismissed}

// FollowUp is something of the user's the bot keeps in mind for them.
type FollowUp struct {
	ID    string `json:"id"`
	Kind  string `json:"kind"`
	Title string `json:"title"`
	// Quote is what the user said, in the message MessageID. A bot's own entry has none.
	Quote     string `json:"quote,omitempty"`
	MessageID string `json:"messageId,omitempty"`
	// Due is when, unix ms; with DueDay noon of the day it is due on, at no set time. 0 is no date.
	Due    int64  `json:"due,omitempty"`
	DueDay bool   `json:"dueDay,omitempty"`
	State  string `json:"state"`
	// Until is when one put off is brought up again, unix ms.
	Until int64 `json:"until,omitempty"`
	// Told is when the bot brought it up, ClosedAt when it was done or dismissed, unix ms.
	Told     int64 `json:"told,omitempty"`
	At       int64 `json:"at"` // unix ms
	ClosedAt int64 `json:"closedAt,omitempty"`
}

// BotFollowUps is the bot's follow-ups, open ones first, sent whole on hello and on each change.
type BotFollowUps struct {
	Type  string     `json:"type"`
	BotID string     `json:"botId"`
	Items []FollowUp `json:"items"`
}

func NewBotFollowUps(bot string, items []FollowUp) BotFollowUps {
	if items == nil {
		items = []FollowUp{}
	}
	return BotFollowUps{"bots.followups", bot, items}
}

// BotMemoryChanged says a bot's soul or memory changed, so a client showing them asks again.
type BotMemoryChanged struct {
	Type  string `json:"type"`
	BotID string `json:"botId"`
}

func NewBotMemoryChanged(bot string) BotMemoryChanged {
	return BotMemoryChanged{"bots.memory.changed", bot}
}
