package ops

import (
	"context"

	"pocketd/internal/voice"
)

func (s *Server) voiceOp(ctx context.Context, m Msg) Msg {
	var text string
	var err error
	switch m.Op {
	case "voice.check":
		err = s.Voice.Check(ctx)
	case "voice.start":
		err = s.Voice.Start(ctx, voice.To{Agent: m.Agent, Account: m.Key, Project: m.Cwd})
	case "voice.heard":
		text = s.Voice.Heard()
	case "voice.stop":
		text, err = s.Voice.Stop(ctx)
	default:
		err = s.Voice.Cancel(ctx)
	}
	if err != nil {
		return Msg{Ev: "error", Error: err.Error()}
	}
	return Msg{Ev: "ok", Text: text}
}
