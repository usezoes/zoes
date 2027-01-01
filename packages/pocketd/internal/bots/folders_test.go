package bots

import (
	"reflect"
	"strings"
	"testing"

	"pocketd/internal/proto"
)

func TestFoldersHoldBotsAndGroupsAndLastPastARestart(t *testing.T) {
	w := newWorld(t)
	b := w.open(t)
	lead := create(t, b, proto.NewBot{Name: "Lead", Provider: "claude", Access: "ask"})
	qa := create(t, b, proto.NewBot{Name: "QA", Provider: "claude", Access: "ask"})
	crew := "g1"
	if err := b.CreateGroup(crew, proto.GroupEdit{Bots: []string{lead.ID, qa.ID}}); err != nil {
		t.Fatal(err)
	}
	p := func(s string) *string { return &s }
	ok := func(err error) {
		t.Helper()
		if err != nil {
			t.Fatal(err)
		}
	}
	is := func(want ...proto.BotFolder) {
		t.Helper()
		if got, err := b.Folders(); err != nil || !reflect.DeepEqual(got, want) {
			t.Fatalf("%+v %v, want %+v", got, err, want)
		}
	}

	ok(b.SetFolder(proto.FolderEdit{Name: " Product "}))
	ok(b.SetFolder(proto.FolderEdit{Name: "Ops", Color: p("gray"), Icon: p("🛠️")}))
	ok(b.PutInFolder([]string{qa.ID, crew}, "product"))
	ok(b.SetFolder(proto.FolderEdit{Name: "PRODUCT"}))
	is(proto.BotFolder{Name: "PRODUCT", Color: "blue", Members: []string{qa.ID, crew}}, proto.BotFolder{Name: "Ops", Color: "gray", Icon: "🛠️", Members: []string{}})

	ok(b.SetFolder(proto.FolderEdit{Was: "Product", Name: "Products", Icon: p("🚀")}))
	ok(b.PutInFolder([]string{crew}, "Ops"))
	b = w.open(t)
	is(proto.BotFolder{Name: "Products", Color: "blue", Icon: "🚀", Members: []string{qa.ID}}, proto.BotFolder{Name: "Ops", Color: "gray", Icon: "🛠️", Members: []string{crew}})

	for name, x := range map[string]struct{ got, want error }{
		"a blank name":               {b.SetFolder(proto.FolderEdit{Name: "  "}), ErrFolderName},
		"a name that is taken":       {b.SetFolder(proto.FolderEdit{Was: "Ops", Name: "products"}), ErrFolderTaken},
		"a change to none":           {b.SetFolder(proto.FolderEdit{Was: "Gone", Name: "Here"}), ErrNoFolder},
		"a move into none":           {b.PutInFolder([]string{lead.ID}, "Gone"), ErrNoFolder},
		"a bot there isn't":          {b.PutInFolder([]string{lead.ID, "b9"}, "Ops"), ErrFolderMember},
		"the end of one there isn't": {b.DeleteFolder("Gone"), ErrNoFolder},
	} {
		if x.got != x.want {
			t.Errorf("%s: %v", name, x.got)
		}
	}

	ok(b.Delete(qa.ID))
	is(proto.BotFolder{Name: "Products", Color: "blue", Icon: "🚀", Members: []string{}}, proto.BotFolder{Name: "Ops", Color: "gray", Icon: "🛠️", Members: []string{crew}})
	ok(b.PutInFolder([]string{lead.ID}, "Products"))
	ok(b.DeleteFolder("products"))
	ok(b.PutInFolder([]string{crew}, ""))
	is(proto.BotFolder{Name: "Ops", Color: "gray", Icon: "🛠️", Members: []string{}})
	if _, found := b.Get(lead.ID); !found {
		t.Fatal("the folder took its bot with it")
	}
}

func TestABotNamesWhatItMovesByIdOrName(t *testing.T) {
	w := newWorld(t)
	b := w.open(t)
	lead := create(t, b, proto.NewBot{Name: "Lead", Provider: "claude", Access: "ask"})
	qa := create(t, b, proto.NewBot{Name: "QA", Provider: "claude", Access: "ask"})
	named := "qa"
	for id, name := range map[string]*string{"g1": nil, "g2": &named} {
		if err := b.CreateGroup(id, proto.GroupEdit{Name: name, Bots: []string{lead.ID, qa.ID}}); err != nil {
			t.Fatal(err)
		}
	}
	if got, err := b.Listed([]string{"@lead", qa.ID, "Lead, QA"}); err != nil || !reflect.DeepEqual(got, []string{lead.ID, qa.ID, "g1"}) {
		t.Fatalf("%v %v", got, err)
	}
	for to, says := range map[string]string{"QA": "More than one", "Ghost": "no bot or group Ghost"} {
		if _, err := b.Listed([]string{to}); err == nil || !strings.Contains(err.Error(), says) {
			t.Errorf("%s: %v", to, err)
		}
	}
}
