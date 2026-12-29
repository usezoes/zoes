package statedb

import (
	"database/sql"
	"io/fs"
	"os"
	"slices"
)

// The bots' migrations began at botsWere on their branch, until main gave its numbers to the sandboxes'.
const botsWere, botsAre = 53, 55

// renumber has a database that ran the bots' migrations under their old numbers count them under the new ones, and
// runs those of main it passed over. The database as it was stays beside it.
func renumber(db *sql.DB, path string) error {
	var old bool
	if err := db.QueryRow(`SELECT EXISTS (SELECT 1 FROM sqlite_master WHERE name = 'zoes_bots') AND NOT EXISTS (SELECT 1 FROM sqlite_master WHERE name = 'sandboxes')`).Scan(&old); err != nil || !old {
		return err
	}
	if err := backUp(db, path+".bak-before-renumber"); err != nil {
		return err
	}
	names, err := fs.Glob(migrations, "migrations/05[34]_*.sql")
	if err != nil {
		return err
	}
	slices.Sort(names)
	tx, err := db.Begin()
	if err != nil {
		return err
	}
	defer tx.Rollback()
	if _, err := tx.Exec(`UPDATE schema_version SET version = version + ? WHERE version >= ?`, botsAre-botsWere, botsWere); err != nil {
		return err
	}
	for i, name := range names {
		body, err := fs.ReadFile(migrations, name)
		if err != nil {
			return err
		}
		if _, err := tx.Exec(string(body)); err != nil {
			return err
		}
		if _, err := tx.Exec(`INSERT INTO schema_version (version) VALUES (?)`, botsWere+i); err != nil {
			return err
		}
	}
	return tx.Commit()
}

func backUp(db *sql.DB, to string) error {
	part := to + ".part"
	if err := os.RemoveAll(part); err != nil {
		return err
	}
	if _, err := db.Exec(`VACUUM INTO ?`, part); err != nil {
		return err
	}
	if err := os.Chmod(part, 0o600); err != nil {
		return err
	}
	return os.Rename(part, to)
}
