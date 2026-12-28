package bots

import (
	"context"
	"encoding/json"
	"os"
	"path/filepath"
	"slices"
	"testing"

	"pocketd/internal/proto"
)

// RouteCase is a message in a group and the bots it may go to. The first of Bots leads.
type RouteCase struct {
	Bots [][2]string `json:"bots"` // name and what it is for
	Said []string    `json:"said"`
	Text string      `json:"text"`
	Want [][]string  `json:"want"`
}

func RouteCases(t *testing.T, set string) (cases []RouteCase) {
	t.Helper()
	raw, err := os.ReadFile(filepath.Join("testdata", "route", set+".json"))
	if err == nil {
		err = json.Unmarshal(raw, &cases)
	}
	if err != nil {
		t.Fatal(err)
	}
	return cases
}

// Choose is whom ask picks, and whether that is one of Want.
func (c RouteCase) Choose(ctx context.Context, ask func(context.Context, Aside) (string, error)) (got []string, right bool, err error) {
	var present []proto.Bot
	var cards []string
	for i, b := range c.Bots {
		present = append(present, proto.Bot{ID: b[0], Name: b[0]})
		cards = append(cards, card(b[0], short(oneLine(b[1]), maxAbout), i == 0))
	}
	out, err := ask(ctx, Aside{Prompt: choosePrompt(cards, c.Said, c.Text), Small: true})
	if err != nil {
		return nil, false, err
	}
	to, err := chosen(out, present)
	for _, x := range to {
		got = append(got, x.Name)
	}
	slices.Sort(got)
	return got, slices.ContainsFunc(c.Want, func(w []string) bool { return slices.Equal(slices.Sorted(slices.Values(w)), got) }), err
}
