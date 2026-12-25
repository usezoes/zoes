package timeline

import "strings"

const (
	noteStart = "<zoes-note>"
	noteEnd   = "</zoes-note>"
)

// Noted is text with what pocketd tells the agent ahead of it, marked so that WithoutNote finds it.
func Noted(note, text string) string {
	return noteStart + "\n" + strings.ReplaceAll(note, noteEnd, "</ zoes-note>") + "\n" + noteEnd + "\n\n" + text
}

// WithoutNote is a prompt as the agent recorded it, without the notes Noted put ahead of it: no one typed those.
func WithoutNote(text string) string {
	for strings.HasPrefix(text, noteStart) {
		_, rest, ok := strings.Cut(text, noteEnd)
		if !ok {
			break
		}
		text = strings.TrimLeft(rest, "\n")
	}
	return text
}
