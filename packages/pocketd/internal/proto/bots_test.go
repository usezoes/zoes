package proto

import "testing"

func TestAReactionIsAnyEmojiAndNoWords(t *testing.T) {
	for _, emoji := range append([]string{"", "🫠", "1️⃣", "ℹ️", "↔️", "🇻🇳", "🏴󠁧󠁢󠁥󠁮󠁧󠁿", "👩‍❤️‍💋‍👨", "🧑🏽‍🚀"}, BotReactions...) {
		if !ValidEmoji(emoji) {
			t.Errorf("%q was refused", emoji)
		}
	}
	for _, text := range []string{"x", "1", ":)", "👍 do it", "chữ", "\xff", "👍\n", "👍👍👍👍👍👍👍👍👍👍👍👍👍👍👍👍👍"} {
		if ValidEmoji(text) {
			t.Errorf("%q was taken", text)
		}
	}
}
