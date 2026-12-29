package statedb

import (
	"database/sql"
	"fmt"
	"io/fs"
	"os"
	"path/filepath"
	"testing"
	"testing/fstest"

	"pocketd/internal/sqlmigrate"
)

// branch is the migrations of the bots' branch up to n, under the numbers they had there.
func branch(t *testing.T, n int) fstest.MapFS {
	t.Helper()
	was := fstest.MapFS{}
	for name, f := range upTo(t, n+botsAre-botsWere).(fstest.MapFS) {
		at := 0
		fmt.Sscanf(filepath.Base(name), "%d_", &at)
		switch {
		case at >= botsAre:
			was[fmt.Sprintf("migrations/%03d%s", at-(botsAre-botsWere), filepath.Base(name)[3:])] = f
		case at < botsWere:
			was[name] = f
		}
	}
	return was
}

func TestADatabaseOfMainOneOfTheBotsBranchAndAnEmptyOneOpenAlikeWithTheirRows(t *testing.T) {
	host := `INSERT INTO hosts (id, name, target, position) VALUES ('vps', 'vps', '{}', 0)`
	bot := `INSERT INTO zoes_bots (id, name, provider, model, effort, access, created_at) VALUES ('b1', 'Scout', 'claude', '', '', 'auto', 1)`
	open := func(from fs.FS, rows ...string) (string, *sql.DB) {
		home := t.TempDir()
		if err := os.MkdirAll(filepath.Join(home, "state"), 0o700); err != nil {
			t.Fatal(err)
		}
		if from != nil {
			old, err := sql.Open("sqlite", Path(home)+"?_pragma=foreign_keys(on)")
			if err != nil {
				t.Fatal(err)
			}
			old.SetMaxOpenConns(1)
			if err := sqlmigrate.Run(old, from); err != nil {
				t.Fatal(err)
			}
			for _, q := range append(rows, `INSERT INTO meta (key, value) VALUES ('imported_at', '1')`) {
				if _, err := old.Exec(q); err != nil {
					t.Fatalf("%s: %v", q, err)
				}
			}
			old.Close()
		}
		db, err := Open(home)
		if err != nil {
			t.Fatal(err)
		}
		// Again, as at every start.
		db.Close()
		if db, err = Open(home); err != nil {
			t.Fatal(err)
		}
		t.Cleanup(func() { db.Close() })
		return home, db
	}
	schema := func(db *sql.DB) (s string) {
		if err := db.QueryRow(`SELECT group_concat(name || sql, char(10)) FROM (SELECT name, sql FROM sqlite_master WHERE sql IS NOT NULL ORDER BY name)`).Scan(&s); err != nil {
			t.Fatal(err)
		}
		return s
	}
	numbers := func(db *sql.DB) (s string) {
		if err := db.QueryRow(`SELECT group_concat(version) FROM (SELECT version FROM schema_version ORDER BY version)`).Scan(&s); err != nil {
			t.Fatal(err)
		}
		return s
	}
	count := func(db *sql.DB, q string) (n int) {
		if err := db.QueryRow(q).Scan(&n); err != nil {
			t.Fatalf("%s: %v", q, err)
		}
		return n
	}
	_, empty := open(nil)
	want, ran := schema(empty), numbers(empty)
	// 63 was the last of them on the branch.
	for at := botsWere - 1; at <= 63; at++ {
		rows := []string{host}
		if at >= botsWere {
			rows = append(rows, bot)
		}
		home, db := open(branch(t, at), rows...)
		if got := schema(db); got != want {
			t.Errorf("a branch at %d has another schema than an empty database", at)
		}
		if got := numbers(db); got != ran {
			t.Errorf("a branch at %d counts %s, want %s", at, got, ran)
		}
		if n := count(db, `SELECT (SELECT COUNT(*) FROM hosts) + (SELECT COUNT(*) FROM zoes_bots)`); n != len(rows) {
			t.Errorf("a branch at %d kept %d of %d rows", at, n, len(rows))
		}
		if _, err := os.Stat(Path(home) + ".bak-before-renumber"); (err == nil) != (at >= botsWere) {
			t.Errorf("a branch at %d: the copy: %v", at, err)
		}
	}
	_, main := open(upTo(t, 54), host)
	if schema(main) != want || numbers(main) != ran || count(main, `SELECT COUNT(*) FROM hosts`) != 1 {
		t.Error("a database of main opens otherwise than an empty one")
	}
}
