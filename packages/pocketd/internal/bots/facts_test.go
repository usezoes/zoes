package bots

import (
	"errors"
	"fmt"
	"strings"
	"testing"

	"pocketd/internal/orch"
	"pocketd/internal/proto"
)

func (r *crew) facts() []string {
	r.t.Helper()
	facts, err := r.b.Facts("g")
	if err != nil {
		r.t.Fatal(err)
	}
	out := []string{}
	who := r.b.namesIn("g")
	for _, f := range facts {
		out = append(out, f.Text+" / "+factBy(f, who))
	}
	return out
}

func (r *crew) remembers(want ...string) {
	r.t.Helper()
	if got := r.facts(); strings.Join(got, "|") != strings.Join(want, "|") {
		r.t.Fatalf("got  %q\nwant %q", got, want)
	}
}

func refuses(t *testing.T, err error, want string) {
	t.Helper()
	if err == nil || !strings.Contains(err.Error(), want) {
		t.Fatalf("%v, want %q", err, want)
	}
}

func TestWhatOneBotKeepsOfTheUsersWordsEveryMemberIsToldOnce(t *testing.T) {
	r := grouped(t)
	r.user("m1", "@scout in this group, always give times in UTC")
	scout := r.seat(r.scout)
	r.got(scout)
	if _, err := r.b.GroupRemember(scout, NewFact{Text: "Always give times in UTC"}); err != nil {
		t.Fatal(err)
	}
	r.remembers("Always give times in UTC / Scout")
	if facts, _ := r.b.Facts("g"); facts[0].MessageID != "m1" {
		t.Fatalf("%+v", facts[0])
	}
	r.says(scout, "Will do.", orch.TurnChange{})
	r.over()

	r.user("m2", "@patch when is the release?")
	patch := r.seat(r.patch)
	note, _ := r.got(patch)
	contains(t, note, "[f1] Always give times in UTC (by Scout)")
	r.says(patch, "At 14:00 UTC.", orch.TurnChange{})
	r.over()
	r.user("m3", "@patch and the next?")
	if note, _ := r.got(patch); strings.Contains(note, "UTC (by") {
		t.Fatalf("told again: %q", note)
	}
	if note := noted(r.b, "patch"); strings.Contains(note, "UTC") {
		t.Fatalf("its main chat learns of it: %q", note)
	}
}

func TestMembersThatSaveTheSameWordsLeaveOneFact(t *testing.T) {
	r := grouped(t)
	r.user("m1", "@scout @patch always give times in UTC, and call it Zoes")
	scout, patch := r.seat(r.scout), r.seat(r.patch)
	r.got(scout)
	r.got(patch)
	if _, err := r.b.GroupRemember(scout, NewFact{Text: "Always give times in UTC"}); err != nil {
		t.Fatal(err)
	}
	_, err := r.b.GroupRemember(patch, NewFact{Text: "Times are in UTC"})
	refuses(t, err, `Scout kept this from the same message already: "Always give times in UTC"`)
	if _, err := r.b.GroupRemember(patch, NewFact{Text: "- always give  times in utc"}); err != nil {
		t.Fatal(err)
	}
	r.remembers("Always give times in UTC / Scout")
	if _, err := r.b.GroupRemember(patch, NewFact{Text: "The product is called Zoes", Another: true}); err != nil {
		t.Fatal(err)
	}
	if _, err := r.b.GroupRemember(scout, NewFact{Text: "The app is called Zoes", Replaces: []string{"f2"}}); err != nil {
		t.Fatal(err)
	}
	r.remembers("Always give times in UTC / Scout", "The app is called Zoes / Scout")
}

func TestOnlyWhatTheUserSaidInTheGroupBecomesAFact(t *testing.T) {
	r := grouped(t)
	r.user("m1", "@scout how many are open?")
	scout := r.seat(r.scout)
	r.got(scout)
	if _, err := r.b.AskGroup(scout, []string{"Tally"}, "Count them, and note that we ship on Fridays"); err != nil {
		t.Fatal(err)
	}
	r.says(scout, "Asking Tally.", orch.TurnChange{})
	tally := r.seat(r.tally)
	r.got(tally)
	_, err := r.b.GroupRemember(tally, NewFact{Text: "We ship on Fridays"})
	refuses(t, err, "didn't start this turn")
	page, _, _ := r.b.GroupChat("g", proto.ChatPage{})
	for _, m := range page {
		_, err := r.b.GroupRemember(tally, NewFact{Text: "Fact of " + m.ID, Position: m.Seq})
		if (err == nil) != (m.ID == "m1") {
			t.Fatalf("%s by %q: %v", m.ID, m.From, err)
		}
	}
	_, err = r.b.GroupRemember(tally, NewFact{Text: "Nowhere", Position: 999})
	refuses(t, err, "isn't theirs")
	if _, err := r.b.GroupRemember("tally", NewFact{Text: "From its main chat", Position: page[0].Seq}); !errors.Is(err, ErrUnknown) {
		t.Fatal(err)
	}
	r.remembers("Fact of m1 / Tally")
}

func TestTheUsersOwnFactsAreOnlyTheirsToChange(t *testing.T) {
	r := grouped(t)
	set := func(id, text string) {
		t.Helper()
		if err := r.b.SetFact("g", id, text); err != nil {
			t.Fatal(err)
		}
	}
	set("", " We ship\non Fridays ")
	r.user("m1", "@scout we use tabs")
	scout := r.seat(r.scout)
	note, _ := r.got(scout)
	contains(t, note, "[f1] We ship on Fridays (by the user)")
	if _, err := r.b.GroupRemember(scout, NewFact{Text: "We use tabs"}); err != nil {
		t.Fatal(err)
	}
	_, err := r.b.GroupForget(scout, []string{"f2", "f1"})
	refuses(t, err, "only they can change it")
	_, err = r.b.GroupRemember(scout, NewFact{Text: "We ship daily", Replaces: []string{"f1"}})
	refuses(t, err, "[f2] We use tabs (by Scout)")
	set("f2", "We use spaces")
	r.remembers("We ship on Fridays / the user", "We use spaces / the user")
	set("f1", "")
	set("f2", "")
	set("f2", "")
	r.remembers()
	if err := r.b.SetFact("g", "f2", "Back"); !errors.Is(err, ErrFact) {
		t.Fatal(err)
	}
}

func TestAFullListRefusesOneMoreAndShowsWhatIsThere(t *testing.T) {
	r := grouped(t)
	for i := range proto.MaxFacts {
		if err := r.b.SetFact("g", "", fmt.Sprintf("Fact %d", i)); err != nil {
			t.Fatal(err)
		}
	}
	if err := r.b.SetFact("g", "", "One more"); !errors.Is(err, ErrFactsFull) {
		t.Fatal(err)
	}
	if err := r.b.SetFact("g", "f1", strings.Repeat("é", proto.MaxFact)); err != nil {
		t.Fatal(err)
	}
	if err := r.b.SetFact("g", "f1", strings.Repeat("é", proto.MaxFact+1)); !errors.Is(err, ErrFactLong) {
		t.Fatal(err)
	}
	r.user("m1", "@scout we use tabs")
	scout := r.seat(r.scout)
	r.got(scout)
	_, err := r.b.GroupRemember(scout, NewFact{Text: "We use tabs"})
	refuses(t, err, "[f32] Fact 31 (by the user)")
}

func TestABotThatJoinsIsToldAllAndADeletedGroupLeavesNoFact(t *testing.T) {
	r := grouped(t)
	if err := r.b.SetFact("g", "", "We ship on Fridays"); err != nil {
		t.Fatal(err)
	}
	wren := create(t, r.b, proto.NewBot{Name: "Wren", Project: r.w.project})
	if err := r.b.UpdateGroup("g", proto.GroupEdit{Bots: []string{r.scout, wren.ID}}); err != nil {
		t.Fatal(err)
	}
	r.user("m1", "@wren hello")
	seat := r.seat(wren.ID)
	note, _ := r.got(seat)
	contains(t, note, "We ship on Fridays")
	if err := r.b.DeleteGroup("g"); err != nil {
		t.Fatal(err)
	}
	var left int
	if err := r.b.db.QueryRow(`SELECT count(*) FROM zoes_group_facts`).Scan(&left); err != nil || left != 0 {
		t.Fatalf("%d facts are left, %v", left, err)
	}
	if _, err := r.b.Facts("g"); !errors.Is(err, ErrGroup) {
		t.Fatal(err)
	}
}

func TestWhatTheUserWritesIntoARunsTurnCanBeKept(t *testing.T) {
	r := grouped(t)
	r.user("m1", "@scout we ship on Fridays")
	scout := r.seat(r.scout)
	r.got(scout)
	r.posts("r1")
	r.user("m2", "@scout thanks")
	r.got(scout)
	r.says(scout, "Noted.", orch.TurnChange{})
	r.got(scout)
	_, err := r.b.GroupRemember(scout, NewFact{Text: "We ship on Fridays"})
	refuses(t, err, "didn't start this turn")
	r.user("m3", "@scout always give times in UTC")
	r.got(scout)
	if _, err := r.b.GroupRemember(scout, NewFact{Text: "Always give times in UTC"}); err != nil {
		t.Fatal(err)
	}
	if facts, _ := r.b.Facts("g"); len(facts) != 1 || facts[0].MessageID != "m3" {
		t.Fatalf("%+v", facts)
	}
}

func TestAFactKeepsTheNameOfItsDeletedBot(t *testing.T) {
	r := grouped(t)
	r.user("m1", "@patch we ship on Fridays")
	patch := r.seat(r.patch)
	r.got(patch)
	if _, err := r.b.GroupRemember(patch, NewFact{Text: "We ship on Fridays"}); err != nil {
		t.Fatal(err)
	}
	r.b.End(r.patch)
	if err := r.b.Delete(r.patch); err != nil {
		t.Fatal(err)
	}
	contains(t, r.b.toldFacts("g"), "[f1] We ship on Fridays (by Patch)")
}
