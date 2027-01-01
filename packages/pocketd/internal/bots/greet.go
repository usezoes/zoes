package bots

import (
	"strings"

	"pocketd/internal/proto"
)

const greeting = `From Zoes: the user has just made you, and this is the first turn of your chat with them. They don't see this message.

Greet them with one question, asked with your question tool (AskUserQuestion, or ask_user when you have that) before you write or do anything else: the question is the greeting. Say in a sentence who you are and what you could take off their hands, going by your name, your soul and your project, then ask what to start with. Give three options, each a small first task you could do for them, in the words they would use to ask you for it, with a line on what they get. They pick one, or write their own. Don't list features, and don't ask how to set you up.

Then do what they chose. If they leave it unanswered, say in one friendly line that they can write whenever they like, and stop.`

// Greet has a bot whose chat is still empty speak first, in language, a BCP 47 tag, or in that of its soul for "".
func (b *Bots) Greet(bot, language string) error {
	x, ok := b.Get(bot)
	if !ok {
		return ErrUnknown
	}
	if said, _, err := b.Chat(bot, "", proto.ChatPage{Limit: 1}); err != nil || len(said) > 0 {
		return err
	}
	in := "Write in the language your soul is in."
	if language = strings.TrimSpace(language); language != "" {
		in = "Write in the language " + language + ", unless your soul is in another."
	}
	b.chats.greeting.Store(bot, true)
	return b.Sessions.Wake(x.AgentID, "", greeting+"\n\n"+in)
}

// spokenOver reports, once, whether the user writes to bot before its greeting is in the chat.
func (b *Bots) spokenOver(bot string) bool {
	if _, greets := b.chats.greeting.LoadAndDelete(bot); !greets {
		return false
	}
	said, _, err := b.Chat(bot, "", proto.ChatPage{Limit: 1})
	return err == nil && len(said) == 0
}
