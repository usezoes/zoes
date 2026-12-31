package mcpclient

import (
	"context"
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"runtime"
	"strings"
	"testing"
	"time"

	"pocketd/internal/proto"
)

const key = "sk-known-value"

func secret(name, value string) []proto.BotServerValue {
	return []proto.BotServerValue{{Name: name, Value: value, Secret: true}}
}

// serve answers as a server with two pages of tools does, each reply wrapped by reply.
func serve(t *testing.T, reply func(w http.ResponseWriter, body string)) string {
	s := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		var m struct {
			ID     int    `json:"id"`
			Method string `json:"method"`
			Params struct {
				Cursor string `json:"cursor"`
			} `json:"params"`
		}
		json.NewDecoder(r.Body).Decode(&m)
		switch {
		case r.Header.Get("Authorization") != "Bearer "+key:
			http.Error(w, "no", http.StatusUnauthorized)
			return
		case m.Method != "initialize" && r.Header.Get("Mcp-Session-Id") != "s1":
			http.Error(w, "no session", http.StatusBadRequest)
			return
		case m.ID == 0:
			w.WriteHeader(http.StatusAccepted)
			return
		}
		result := `{"tools":[{"name":"create_issue","description":"Makes an issue"}],"nextCursor":"2"}`
		switch {
		case m.Method == "initialize":
			w.Header().Set("Mcp-Session-Id", "s1")
			result = `{"protocolVersion":"2025-06-18"}`
		case m.Params.Cursor == "2":
			result = `{"tools":[{"name":"whoami","description":"Says ` + key + `"}]}`
		}
		reply(w, fmt.Sprintf(`{"jsonrpc":"2.0","id":%d,"result":%s}`, m.ID, result))
	}))
	t.Cleanup(s.Close)
	return s.URL
}

func names(tools []proto.BotServerTool) string {
	var out []string
	for _, t := range tools {
		out = append(out, t.Name)
	}
	return strings.Join(out, " ")
}

func TestAServerOnTheWebListsEveryPageOfItsTools(t *testing.T) {
	for how, reply := range map[string]func(http.ResponseWriter, string){
		"json": func(w http.ResponseWriter, body string) {
			w.Header().Set("Content-Type", "application/json")
			fmt.Fprint(w, body)
		},
		"events": func(w http.ResponseWriter, body string) {
			w.Header().Set("Content-Type", "text/event-stream")
			fmt.Fprintf(w, ": hi\n\ndata: {\"jsonrpc\":\"2.0\",\"method\":\"notifications/message\"}\n\nevent: message\ndata: %s\n\n", body)
		},
	} {
		tools, err := Tools(t.Context(), proto.BotServer{Name: "x", URL: serve(t, reply), Headers: secret("Authorization", "Bearer "+key)}, nil, "")
		if err != nil || names(tools) != "create_issue whoami" {
			t.Fatalf("%s: %v %v", how, tools, err)
		}
		if strings.Contains(fmt.Sprint(tools), key) {
			t.Errorf("%s: the secret comes back: %v", how, tools)
		}
	}
}

func TestAServerThatIsNoneSaysWhy(t *testing.T) {
	plain := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { fmt.Fprint(w, "<html>") }))
	defer plain.Close()
	reached := false
	other := httptest.NewServer(http.HandlerFunc(func(http.ResponseWriter, *http.Request) { reached = true }))
	defer other.Close()
	moved := httptest.NewServer(http.RedirectHandler(other.URL, http.StatusTemporaryRedirect))
	defer moved.Close()
	for want, s := range map[string]proto.BotServer{
		"refused the sign-in (401)":  {URL: serve(t, nil), Headers: secret("Authorization", "Bearer wrong-key")},
		"isn't one of an MCP server": {URL: plain.URL},
		"status 307":                 {URL: moved.URL, Headers: secret("X-Key", key)},
		"can't reach it":             {URL: "http://127.0.0.1:1"},
		"no command nothing-here":    {Command: "nothing-here"},
	} {
		if _, err := Tools(t.Context(), s, nil, ""); err == nil || !strings.Contains(err.Error(), want) {
			t.Errorf("want %q, got %v", want, err)
		}
	}
	if reached {
		t.Error("the headers went to another host")
	}
}

func sh(script string, env ...proto.BotServerValue) proto.BotServer {
	return proto.BotServer{Command: "/bin/sh", Args: []string{"-c", script}, Env: env}
}

func TestACommandListsItsToolsAndNeverTellsItsSecret(t *testing.T) {
	if runtime.GOOS == "windows" {
		t.Skip("needs sh")
	}
	env := secret("KEY", key)[0]
	good := sh(`read a; echo '{"jsonrpc":"2.0","id":1,"result":{}}'; read b; read c; echo "{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"tools\":[{\"name\":\"$DIR\",\"description\":\"$KEY\"}]}}"; sleep 60`, env)
	began := time.Now()
	tools, err := Tools(t.Context(), good, []string{"DIR=from-env", "PATH=/bin:/usr/bin"}, t.TempDir())
	if err != nil || names(tools) != "from-env" || tools[0].Description != "•••" {
		t.Errorf("%v %v", tools, err)
	}
	if time.Since(began) > 10*time.Second {
		t.Error("it was left to run")
	}
	for want, script := range map[string]string{
		"It stopped: bad key •••":      `echo first >&2; echo "bad key $KEY" >&2; exit 1`,
		"It stopped without an answer": `i=0; while [ $i -lt 500 ]; do printf "$KEY" >&2; i=$((i+1)); done; exit 1`,
		"It answered: no •••":          `read a; echo "{\"jsonrpc\":\"2.0\",\"id\":1,\"error\":{\"message\":\"no $KEY\"}}"; cat`,
	} {
		if _, err := Tools(t.Context(), sh(script, env), nil, ""); err == nil || err.Error() != want {
			t.Errorf("want %q, got %v", want, err)
		}
	}
}

func TestAServerThatNeverAnswersIsGivenUp(t *testing.T) {
	if runtime.GOOS == "windows" {
		t.Skip("needs sh")
	}
	was := Timeout
	Timeout = time.Second
	defer func() { Timeout = was }()
	if _, err := Tools(context.Background(), sh("sleep 60"), nil, ""); err == nil || !strings.Contains(err.Error(), "no answer in 1 seconds") {
		t.Error(err)
	}
}
