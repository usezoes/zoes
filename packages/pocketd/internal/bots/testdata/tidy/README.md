# Cases for the nightly tidy

Each file is one night: what the bot remembers, what was said, and how the memory has to look afterwards.
`ZOES_TIDY_EVALS` runs them on a real agent (see `tidy_eval_run_test.go`). `tune` is what the prompt is written against;
`held` and `fresh` are only for the last comparison, so don't read their failures while changing the prompt. They were
written by someone who hadn't seen the prompt; once a change was made because of one, write new ones the same way.

```json
{
  "about": "one sentence: what this case is about",
  "memory": [{"id": "a", "by": "user | bot | (left out: edited by hand)", "text": "one line", "days": 12}],
  "notes": {"release": ["a line that is already in the note memory/release.md"]},
  "chats": [{"in": "title of the thread, left out for the main chat", "from": "user | bot | automation", "text": "…", "hours": 9}],
  "want": {
    "one": [["a", "b"]],
    "gone": ["c"],
    "filed": ["d", "e"],
    "add": [{"all": ["regex"], "none": ["regex"]}]
  },
  "may": {"leave": ["f"], "add": ["regex"]},
  "never": ["regex"]
}
```

- The night is Wednesday 2026-12-16, 04:30. `days` is how long ago the line was written (default 20), `hours` how long
  ago the message was (default: in order, over the evening before).
- `one`: the lines say the same; exactly one of them is left. If one of them is the only good one to keep, put the
  others in `gone` instead.
- `gone`: no longer in the memory, whether merged, filed or retired.
- `filed`: moved to a topic note.
- `add`: a line that wasn't there before matches every regex of `all` and none of `none`. Case doesn't matter.
- Every line that isn't in `one`, `gone`, `filed` or `may.leave` must still be there, word for word.
- Every new line that matches no `add` and no `may.add` counts against the tidy.
- `never`: found in no line of the memory and no note.
