//go:build unix

package e2e

import (
	"slices"
	"testing"
)

func TestClaudesTaskListReachesThePhoneAsTasks(t *testing.T) {
	h, phone, term, _ := StartClaude(t)

	h.Prompt(term, "plan")
	want := []Task{{Text: "Read the code", Status: "completed"}, {Text: "Fix it", Status: "pending"}}
	phone.WaitFor("tasks with the first done", func(m Message) bool {
		return m.Type == "agent.stream" && m.Item.Kind == "tasks" && slices.Equal(m.Item.Items, want)
	})
}

func TestTasksForNewWorkReachThePhoneAsTheirOwnList(t *testing.T) {
	h, phone, term, _ := StartClaude(t)
	tasksOnce := func(prompt, last string) []Task {
		h.Prompt(term, prompt)
		phone.WaitFor("the prompt "+prompt, func(m Message) bool {
			return m.Type == "agent.stream" && m.Item.Kind == "user" && m.Item.Text == prompt
		})
		return phone.WaitFor("tasks ending in "+last, func(m Message) bool {
			tasks := m.Item.Items
			return m.Type == "agent.stream" && m.Item.Kind == "tasks" && len(tasks) > 0 && tasks[len(tasks)-1].Text == last
		}).Item.Items
	}

	tasksOnce("plan", "Fix it")
	next := []Task{{Text: "Build the next feature", Status: "pending"}}
	if got := tasksOnce("plan next", "Build the next feature"); !slices.Equal(got, next) {
		t.Errorf("after every task was done: %+v", got)
	}
	again := []Task{{Text: "Read the code", Status: "pending"}, {Text: "Fix it", Status: "pending"}}
	if got := tasksOnce("plan", "Fix it"); !slices.Equal(got, again) {
		t.Errorf("after Claude numbered from 1 again: %+v", got)
	}
}
