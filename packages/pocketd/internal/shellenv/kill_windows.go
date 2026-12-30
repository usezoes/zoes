package shellenv

import (
	"os/exec"
	"strconv"
)

// KillGroup makes a timeout kill cmd's whole process tree.
func KillGroup(cmd *exec.Cmd) {
	cmd.Cancel = func() error {
		return exec.Command("taskkill", "/T", "/F", "/PID", strconv.Itoa(cmd.Process.Pid)).Run()
	}
}
