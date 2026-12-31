package board

import (
	"database/sql"
	"slices"
	"strings"
	"time"
	"unicode/utf8"

	"pocketd/internal/proto"
)

// labelColors are handed out in turn, so labels made one after another differ.
var labelColors = []string{"#eb5757", "#f2994a", "#f2c94c", "#4cb782", "#26b5ce", "#4ea7fc", "#5e6ad2", "#bb87fc", "#f7a1c9", "#95a2b3"}

func (s *Store) Labels() ([]proto.BoardLabel, error) {
	rows, err := s.db.Query(`SELECT name, color FROM board_labels ORDER BY created_at, name`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	labels := []proto.BoardLabel{}
	for rows.Next() {
		var l proto.BoardLabel
		if err := rows.Scan(&l.Name, &l.Color); err != nil {
			return nil, err
		}
		labels = append(labels, l)
	}
	return labels, rows.Err()
}

// AddLabel keeps a new label with the next color; one that exists already stays as it is.
func (s *Store) AddLabel(name string, now time.Time) error {
	name = strings.TrimSpace(name)
	if n := utf8.RuneCountInString(name); n < 1 || n > proto.MaxLabel {
		return ErrInvalid
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	names, err := s.labelNames([]string{name})
	if err != nil {
		return err
	}
	if err := addLabel(s.db, names[0], now); err != nil {
		return err
	}
	s.wake()
	return nil
}

func (s *Store) labelNames(names []string) ([]string, error) {
	labels, err := s.Labels()
	if err != nil {
		return nil, err
	}
	var out []string
	for _, name := range names {
		name = strings.TrimSpace(name)
		if i := slices.IndexFunc(labels, func(l proto.BoardLabel) bool { return strings.EqualFold(l.Name, name) }); i >= 0 {
			name = labels[i].Name
		}
		if !slices.ContainsFunc(out, func(n string) bool { return strings.EqualFold(n, name) }) {
			if len(out) == proto.MaxTicketLabels {
				return nil, ErrInvalid
			}
			out = append(out, name)
		}
	}
	return out, nil
}

func addLabel(db interface {
	QueryRow(string, ...any) *sql.Row
	Exec(string, ...any) (sql.Result, error)
}, name string, now time.Time) error {
	var count int
	if err := db.QueryRow(`SELECT count(*) FROM board_labels`).Scan(&count); err != nil {
		return err
	}
	if _, err := db.Exec(`INSERT INTO board_labels (name, color, created_at) VALUES (?, ?, ?) ON CONFLICT (name) DO NOTHING`,
		name, labelColors[count%len(labelColors)], now.UnixMilli()); err != nil {
		return err
	}
	return nil
}
