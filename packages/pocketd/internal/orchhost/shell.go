package orchhost

import (
	"path"
	"regexp"
	"slices"
	"sort"
	"strings"
)

// shells run a word of theirs, or what they are fed, as a script.
var shells = []string{"bash", "sh", "zsh", "dash", "fish", "eval", "ssh"}

// maxNested is how deep scripts within scripts are read.
const maxNested = 8

// commands are the simple commands of a script, each as its words: those of a pipe or a list apart, and those within
// $(…), backticks or a script for another shell too. A variable the script sets is put in. It reads what agents write,
// not all of the language, and takes what is never closed as closed by the script's end.
func commands(script string) [][]string {
	left := maxNested*len(script) + 1<<16
	return commandsIn(script, 0, &left)
}

// commandsIn reads no more than left, as scripts within scripts can be read over and over.
func commandsIn(script string, depth int, left *int) [][]string {
	if *left -= len(script); *left < 0 {
		return nil
	}
	r := &shellReader{src: script, depth: depth, lines: linesOf(script)}
	r.read(0)
	fill(r.done)
	out := r.done
	if depth == maxNested {
		return out
	}
	for _, words := range r.done {
		i := slices.IndexFunc(words, func(w string) bool { return slices.Contains(shells, path.Base(w)) })
		if i < 0 {
			continue
		}
		for _, w := range words[i+1:] {
			if strings.ContainsAny(w, " \t\n") {
				out = append(out, commandsIn(w, depth+1, left)...)
			}
		}
	}
	return out
}

var (
	sets     = regexp.MustCompile(`(?s)^([A-Za-z_]\w*)=(.*)$`)
	variable = regexp.MustCompile(`\$(?:([A-Za-z_]\w*)|\{([A-Za-z_]\w*)\})`)
)

// maxFilled is how much the variables of a script may add to it.
const maxFilled = 1 << 16

// fill puts what a script sets its variables to where it uses them.
func fill(script [][]string) {
	values, left := map[string]string{}, maxFilled
	for _, words := range script {
		for i, w := range words {
			if len(values) > 0 {
				words[i] = variable.ReplaceAllStringFunc(w, func(use string) string {
					value, set := values[strings.Trim(use, "${}")]
					if !set || len(value) > left {
						return use
					}
					left -= len(value)
					return value
				})
			}
			if m := sets.FindStringSubmatch(words[i]); m != nil {
				values[m[1]] = m[2]
			}
		}
	}
}

// lines are where the lines of a script start, all of them in order and by what they say: as it is, and with one tab for
// any before it.
type lines struct {
	starts []int
	saying map[string][]int
}

func linesOf(script string) *lines {
	l := &lines{saying: map[string][]int{}}
	if !strings.Contains(script, "<<") {
		return l
	}
	at := 0
	for line := range strings.SplitSeq(script, "\n") {
		l.starts = append(l.starts, at)
		l.saying[line] = append(l.saying[line], at)
		if text := "\t" + strings.TrimLeft(line, "\t"); text != line {
			l.saying[text] = append(l.saying[text], at)
		}
		at += len(line) + 1
	}
	return l
}

// from is the first of starts, which are in order, at at or after it; -1 for none.
func from(starts []int, at int) int {
	if i := sort.SearchInts(starts, at); i < len(starts) {
		return starts[i]
	}
	return -1
}

type shellReader struct {
	src   string
	lines *lines
	at    int
	depth int
	word  strings.Builder
	// open is whether a word is being read, which may be empty.
	open  bool
	words []string
	done  [][]string
	// fed is where the heredocs that start after this line end; 0 for none.
	fed int
}

func (r *shellReader) put(s string) {
	r.word.WriteString(s)
	r.open = true
}

func (r *shellReader) endWord() {
	if r.open {
		r.words = append(r.words, r.word.String())
	}
	r.word.Reset()
	r.open = false
}

func (r *shellReader) endCommand() {
	r.endWord()
	if len(r.words) > 0 {
		r.done = append(r.done, r.words)
	}
	r.words = nil
}

func (r *shellReader) next(s string) bool { return strings.HasPrefix(r.src[r.at:], s) }

// read takes in commands up to stop, a parenthesis or backtick that the script around them opened, or 0 for the end.
func (r *shellReader) read(stop byte) {
	defer r.endCommand()
	within := 0
	for r.at < len(r.src) {
		c := r.src[r.at]
		switch {
		case c == stop && within == 0:
			return
		case r.next("\\\n"):
			r.at += 2
		case c == '\\':
			r.put(r.src[min(r.at+1, len(r.src)):min(r.at+2, len(r.src))])
			r.at += 2
		case c == '\'', r.next("$'"):
			r.at += strings.IndexByte(r.src[r.at:], '\'') + 1
			r.quoted('\'', c == '$')
		case c == '"':
			r.at++
			r.quoted('"', true)
		case r.nests():
			r.substitution()
		case c == ' ' || c == '\t' || c == '\r':
			r.endWord()
			r.at++
		case c == '#' && !r.open:
			r.at += lineEnd(r.src[r.at:])
		case r.next("<<") && !r.next("<<<"):
			r.endWord()
			r.at += 2
			r.heredoc()
		case c == '\n':
			r.endCommand()
			r.at = max(r.at+1, r.fed)
			r.fed = 0
		// 2>&1 and &> end no command.
		case c == '&' && (r.at > 0 && r.src[r.at-1] == '>' || r.next("&>")):
			r.put("&")
			r.at++
		case strings.IndexByte(";&|()", c) >= 0:
			r.endCommand()
			r.at++
			if c == '(' {
				within++
			} else if c == ')' {
				within = max(within-1, 0)
			}
		default:
			r.put(r.src[r.at : r.at+1])
			r.at++
		}
	}
}

// quoted reads on to the closing quote.
func (r *shellReader) quoted(quote byte, escapes bool) {
	r.open = true
	for r.at < len(r.src) {
		c := r.src[r.at]
		switch {
		case c == quote:
			r.at++
			return
		case escapes && r.next("\\\n"):
			r.at += 2
		case escapes && c == '\\' && r.at+1 < len(r.src):
			r.put(escaped(quote, r.src[r.at+1]))
			r.at += 2
		case quote == '"' && r.nests():
			r.substitution()
		default:
			r.put(r.src[r.at : r.at+1])
			r.at++
		}
	}
}

// escaped is what \c stands for in "…", or in $'…'.
func escaped(quote, c byte) string {
	switch {
	case quote == '\'' && c == 'n':
		return "\n"
	case quote == '\'' && c == 't':
		return "\t"
	case quote == '"' && strings.IndexByte("$`\"\\", c) < 0:
		return "\\" + string(c)
	}
	return string(c)
}

func (r *shellReader) nests() bool {
	return r.depth < maxNested && (r.next("$(") || r.src[r.at] == '`')
}

// substitution takes in the commands of $(…) or `…`, and keeps it in the word as it is written.
func (r *shellReader) substitution() {
	from, stop := r.at, byte('`')
	if r.next("$(") {
		r.at++
		stop = ')'
	}
	in := &shellReader{src: r.src, at: r.at + 1, depth: r.depth + 1, lines: r.lines}
	in.read(stop)
	r.at = min(in.at+1, len(r.src))
	r.done = append(r.done, in.done...)
	r.put(r.src[from:r.at])
}

// heredoc makes the lines a command is fed a word of it, after a <<.
func (r *shellReader) heredoc() {
	tabs := r.next("-")
	if tabs {
		r.at++
	}
	r.at += len(r.src[r.at:]) - len(strings.TrimLeft(r.src[r.at:], " \t"))
	name := r.src[r.at:]
	if i := strings.IndexAny(name, " \t\n;&|<>()"); i >= 0 {
		name = name[:i]
	}
	r.at += len(name)
	name = strings.Trim(name, `'"\`)
	body := r.fed
	if body == 0 {
		body = from(r.lines.starts, r.at)
	}
	ends := r.lines.saying[name]
	if tabs {
		ends = r.lines.saying["\t"+name]
	}
	// One that never ends may be none: 1<<2.
	end := from(ends, body)
	if name == "" || body < 0 || end < 0 {
		return
	}
	r.words = append(r.words, "<<", r.src[body:end])
	r.fed = end + lineEnd(r.src[end:])
}

func lineEnd(s string) int {
	if i := strings.IndexByte(s, '\n'); i >= 0 {
		return i
	}
	return len(s)
}
