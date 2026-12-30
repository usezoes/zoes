// Package broker holds approvals open until the phone or the desktop answers.
package broker

import (
	"context"
	"crypto/rand"
	"encoding/hex"
	"maps"
	"slices"
	"sync"
	"time"

	"pocketd/internal/hub"
	"pocketd/internal/proto"
)

// Timeout is how long a watched session's request waits for an answer before it is denied.
var Timeout = 10 * time.Minute

type pending struct {
	seq    int
	req    proto.PermissionRequest
	key    string
	answer chan Answer
}

// Answer is the phone's reply. Option is one of the request's Options;
// Message is feedback sent with a deny; Answers answer an AskUserQuestion,
// keyed by question.
type Answer struct {
	Decision, Option, Message string
	Who                       string
	// Gone is a deny nobody gave: the request timed out, or its session ended.
	Gone bool
	// TimedOut is a deny nobody gave in time, while the session goes on.
	TimedOut bool
	Answers  map[string]string
}

type Broker struct {
	// OnAsk runs after each new request is shown, outside the lock. Set it before the first Ask.
	OnAsk func(proto.PermissionRequest)
	// OnClose runs after a request closes, with its answer, outside the lock. Set it before the first Ask.
	OnClose func(proto.PermissionRequest, Answer)

	mu   sync.Mutex
	hub  *hub.Hub
	seq  int
	open map[string]*pending
}

// newRequestID is random so a phone can't answer a request it was never shown.
func newRequestID() string {
	b := make([]byte, 16)
	rand.Read(b)
	return hex.EncodeToString(b)
}

func New(h *hub.Hub) *Broker { return &Broker{hub: h, open: map[string]*pending{}} }

// Ask shows req on every phone and returns its answer, whose Decision is
// "allow" or "deny", or "" when the desktop answered first (see Dismiss).
// key identifies the same request as seen by the provider, so Dismiss can
// find it. Ask assigns req.RequestID. It is denied after Timeout.
func (b *Broker) Ask(ctx context.Context, req proto.PermissionRequest, key string) Answer {
	return b.ask(ctx, req, key, nil)
}

// AskOnce is Ask for what is asked once at a time, and is no longer open once it is settled elsewhere, which drops the
// request: of two with key, the newer takes the place of the older.
func (b *Broker) AskOnce(ctx context.Context, req proto.PermissionRequest, key string, open func() bool) Answer {
	return b.ask(ctx, req, key, open)
}

func (b *Broker) ask(ctx context.Context, req proto.PermissionRequest, key string, open func() bool) Answer {
	b.mu.Lock()
	var older []string
	for id, p := range b.open {
		if open != nil && p.key == key {
			older = append(older, id)
		}
	}
	b.seq++
	req.RequestID = newRequestID()
	p := &pending{seq: b.seq, req: req, key: key, answer: make(chan Answer, 1)}
	b.open[p.req.RequestID] = p
	// Publishing under the lock keeps a phone from seeing or resolving the
	// request before every other phone has been told about it.
	b.hub.PublishFor(p.req.AgentID, proto.NewPermissionRequest(p.req))
	b.mu.Unlock()
	if b.OnAsk != nil {
		b.OnAsk(p.req)
	}

	// Settled just before the request was there to drop.
	if open != nil && !open() {
		older = append(older, p.req.RequestID)
	}
	b.drop(older)

	timer := time.NewTimer(Timeout)
	defer timer.Stop()
	select {
	case d := <-p.answer:
		return d
	case <-ctx.Done():
		return b.giveUp(p, Answer{Gone: true})
	case <-timer.C:
		return b.giveUp(p, Answer{Decision: "deny", Gone: true, TimedOut: true})
	}
}

// giveUp denies p unless an answer already won the race to close it.
func (b *Broker) giveUp(p *pending, a Answer) Answer {
	if _, ok := b.finish(p.req.RequestID, Answer{Decision: "deny", Gone: true, TimedOut: a.TimedOut}); !ok {
		return <-p.answer
	}
	return a
}

// finish closes the request for every phone; false if it was already closed.
func (b *Broker) finish(requestID string, a Answer) (*pending, bool) {
	b.mu.Lock()
	p, ok := b.open[requestID]
	delete(b.open, requestID)
	b.mu.Unlock()
	if ok {
		b.hub.PublishFor(p.req.AgentID, proto.NewPermissionResolved(requestID, a.Decision))
		if b.OnClose != nil {
			b.OnClose(p.req, a)
		}
	}
	return p, ok
}

func (b *Broker) Resolve(requestID string, a Answer) bool {
	p, ok := b.finish(requestID, a)
	if ok {
		p.answer <- a
	}
	return ok
}

// Dismiss closes the oldest open request with key, which the desktop
// already answered; its Ask returns "".
func (b *Broker) Dismiss(key, decision string) {
	for _, id := range b.match(func(p *pending) bool { return p.key == key }) {
		if p, ok := b.finish(id, Answer{Decision: decision}); ok {
			p.answer <- Answer{}
			return
		}
	}
}

// Drop closes the requests with key, which nobody answered and no longer need an answer; their Ask returns "".
func (b *Broker) Drop(key string) { b.drop(b.match(func(p *pending) bool { return p.key == key })) }

func (b *Broker) drop(ids []string) {
	for _, id := range ids {
		if p, ok := b.finish(id, Answer{Decision: "deny", Gone: true}); ok {
			p.answer <- Answer{}
		}
	}
}

// DenyAll denies every open request agentID asked, as the session ends.
func (b *Broker) DenyAll(agentID string) {
	for _, id := range b.match(func(p *pending) bool { return p.req.AgentID == agentID }) {
		if p, ok := b.finish(id, Answer{Decision: "deny", Gone: true}); ok {
			p.answer <- Answer{Decision: "deny", Gone: true}
		}
	}
}

func (b *Broker) match(ok func(*pending) bool) []string {
	var ids []string
	for _, p := range b.sorted() {
		if ok(p) {
			ids = append(ids, p.req.RequestID)
		}
	}
	return ids
}

func (b *Broker) Open() []proto.PermissionRequest {
	out := []proto.PermissionRequest{}
	for _, p := range b.sorted() {
		out = append(out, p.req)
	}
	return out
}

func (b *Broker) sorted() []*pending {
	b.mu.Lock()
	all := slices.Collect(maps.Values(b.open))
	b.mu.Unlock()
	slices.SortFunc(all, func(x, y *pending) int { return x.seq - y.seq })
	return all
}
