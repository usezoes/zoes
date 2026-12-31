package ops

import "context"

func (s *Server) micOp(ctx context.Context, m Msg) Msg {
	var pcm []byte
	var err error
	switch m.Op {
	case "mic.start":
		err = s.Mic.Start(ctx)
	case "mic.heard":
		pcm, err = s.Mic.Heard()
	case "mic.stop":
		pcm, err = s.Mic.Stop()
	default:
		s.Mic.Cancel()
	}
	if err != nil {
		return Msg{Ev: "error", Error: err.Error()}
	}
	return Msg{Ev: "ok", Data: pcm}
}
