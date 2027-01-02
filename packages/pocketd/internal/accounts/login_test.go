package accounts

import (
	"os"
	"path/filepath"
	"testing"
)

func signInClaudeOrg(t *testing.T, s *Store, id, email, org string) {
	t.Helper()
	path := filepath.Join(s.Dir("claude", id), ".claude.json")
	if id == BuiltIn {
		path = filepath.Join(s.Home, ".claude.json")
	}
	write(t, path, map[string]any{"oauthAccount": map[string]any{"emailAddress": email, "organizationType": "claude_max", "organizationUuid": org}})
}

// signOut is the CLI's logout: the login goes and the rest of the folder stays.
func signOut(t *testing.T, s *Store, id string) func() {
	return func() { write(t, filepath.Join(s.Dir("claude", id), ".claude.json"), map[string]any{}) }
}

// signInAgain ends a sign-in on account id that came back as email.
func signInAgain(t *testing.T, s *Store, id, email string) Account {
	t.Helper()
	if err := s.Renew("claude", id, 0); err != nil {
		t.Fatal(err)
	}
	signInClaude(t, s, id, email)
	// The desktop lists accounts while a sign-in runs.
	s.List(none)
	s.Finish("claude", id, signOut(t, s, id))
	a, _ := find(s.List(none), id)
	return a
}

func TestAnAccountSignedInAgainAsAnotherAccountIsSignedOutAndKeepsItsName(t *testing.T) {
	for _, holder := range []string{"work", BuiltIn} {
		s := store(t)
		signInClaude(t, s, BuiltIn, "home@x.com")
		add(t, s, "claude", "work@x.com")
		play := add(t, s, "claude", "play@x.com")
		s.Rename("claude", play, "Play")
		history := filepath.Join(s.Dir("claude", play), "history.jsonl")
		os.WriteFile(history, []byte("kept"), 0o600)
		email := map[string]string{"work": "work@x.com", BuiltIn: "home@x.com"}[holder]

		a := signInAgain(t, s, play, email)
		if a.SignedIn || a.Email != "play@x.com" || a.Label != "Play" || a.Same != "" || a.Error != email+" is already added" {
			t.Errorf("%s: %+v", holder, a)
		}
		if _, err := os.Stat(history); err != nil {
			t.Errorf("%s: its history went: %v", holder, err)
		}
		for _, o := range s.List(none) {
			if o.Email == email && !o.SignedIn {
				t.Errorf("%s was signed out", email)
			}
		}

		if a := signInAgain(t, s, play, "play@x.com"); !a.SignedIn || a.Error != "" {
			t.Errorf("%s: its own login was refused after: %+v", holder, a)
		}
	}
}

func TestAnAccountSignsInAgainAsItselfOrAsSomeoneNew(t *testing.T) {
	s := store(t)
	signInClaude(t, s, BuiltIn, "home@x.com")
	id := add(t, s, "claude", "work@x.com")
	for _, email := range []string{"work@x.com", "Work@X.com", "new@x.com"} {
		if a := signInAgain(t, s, id, email); !a.SignedIn || a.Email != email || a.Error != "" {
			t.Errorf("%s: %+v", email, a)
		}
	}
}

func TestADuplicateSignsInAgainAsItself(t *testing.T) {
	s := store(t)
	signInClaude(t, s, BuiltIn, "home@x.com")
	id := add(t, s, "claude", "work@x.com")
	// As /login inside a session leaves it.
	signInClaude(t, s, id, "home@x.com")
	if a := signInAgain(t, s, id, "home@x.com"); !a.SignedIn || a.Same != BuiltIn || a.Error != "" {
		t.Fatalf("%+v", a)
	}
}

func TestASignedOutAccountStillHoldsItsLogin(t *testing.T) {
	s := store(t)
	work := add(t, s, "claude", "work@x.com")
	play := add(t, s, "claude", "play@x.com")
	signOut(t, s, work)()
	if a := signInAgain(t, s, play, "work@x.com"); a.SignedIn || a.Error != "work@x.com is already added but signed out. Sign in there instead." {
		t.Fatalf("%+v", a)
	}
	s.Rename("claude", work, "Work")
	id, _ := s.Add("claude")
	signInClaude(t, s, id, "work@x.com")
	s.Finish("claude", id, signOut(t, s, id))
	if a, _ := find(s.List(none), id); a.Error != "work@x.com belongs to Work. Sign in there instead." {
		t.Fatalf("%+v", a)
	}
}

func TestOneEmailInTwoOrganizationsIsTwoLogins(t *testing.T) {
	s := store(t)
	signInClaudeOrg(t, s, BuiltIn, "me@x.com", "home")
	id, _ := s.Add("claude")
	signInClaudeOrg(t, s, id, "Me@x.com", "work")
	s.Finish("claude", id, func() { t.Error("signed out the second organization") })
	if a, _ := find(s.List(none), id); !a.SignedIn || a.Same != "" {
		t.Fatalf("%+v", a)
	}
	if best, ok := s.Best("claude", BuiltIn, ""); !ok || best != id {
		t.Fatalf("switching doesn't reach it: %q %v", best, ok)
	}
	third, _ := s.Add("claude")
	signInClaudeOrg(t, s, third, "ME@x.com", "work")
	s.Finish("claude", third, signOut(t, s, third))
	if a, _ := find(s.List(none), third); a.Error != "ME@x.com is already added" {
		t.Fatalf("%+v", a)
	}
}

func TestTheBuiltInLoginKeepsWhateverItSignsInAs(t *testing.T) {
	s := store(t)
	signInClaude(t, s, BuiltIn, "home@x.com")
	id := add(t, s, "claude", "work@x.com")
	if err := s.Renew("claude", BuiltIn, 3); err != nil {
		t.Fatal(err)
	}
	signInClaude(t, s, BuiltIn, "work@x.com")
	s.Finish("claude", BuiltIn, func() { t.Fatal("signed the terminal out") })
	if a, _ := find(s.List(none), id); !a.SignedIn || a.Same != BuiltIn {
		t.Fatalf("%+v", a)
	}
}

func TestAnAccountWithRunningSessionsCantStartASignIn(t *testing.T) {
	s := store(t)
	id := add(t, s, "claude", "work@x.com")
	if err := s.Renew("claude", id, 1); err != ErrRenewRunning {
		t.Fatal(err)
	}
}

func TestAnIndexFromBeforeOrganizationsStillListsItsDuplicates(t *testing.T) {
	s := store(t)
	write(t, filepath.Join(s.Root, "accounts.json"), map[string]any{"accounts": []map[string]any{{"id": "aa", "provider": "claude", "email": "me@x.com", "plan": "Max"}}})
	signInClaudeOrg(t, s, BuiltIn, "me@x.com", "home")
	signInClaudeOrg(t, s, "aa", "me@x.com", "home")
	if a, _ := find(s.List(none), "aa"); !a.SignedIn || a.Same != BuiltIn || a.Error != "" {
		t.Fatalf("%+v", a)
	}
	// Its organization isn't known once it is signed out, so its email decides.
	signOut(t, s, "aa")()
	id, _ := s.Add("claude")
	signInClaudeOrg(t, s, id, "me@x.com", "other")
	s.Finish("claude", id, signOut(t, s, id))
	if a, _ := find(s.List(none), id); a.Error == "" {
		t.Fatalf("%+v", a)
	}
}

func TestARefusedAccountThatWontSignOutCantBeUsed(t *testing.T) {
	s := store(t)
	play := add(t, s, "claude", "play@x.com")
	work := add(t, s, "claude", "work@x.com")
	if err := s.Renew("claude", play, 0); err != nil {
		t.Fatal(err)
	}
	signInClaude(t, s, play, "work@x.com")
	s.Finish("claude", play, func() {})

	for _, a := range s.List(func(string, string) int { return 0 }) {
		if a.ID == play && (a.SignedIn || a.Error == "") || a.ID == work && (!a.SignedIn || a.Same != "") {
			t.Errorf("%+v", a)
		}
	}
}
