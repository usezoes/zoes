//go:build unix

package shellenv

import (
	"os/exec"
	"syscall"
)

// KillGroup makes cmd lead its own group, so a timeout kills what it started too.
func KillGroup(cmd *exec.Cmd) {
	cmd.SysProcAttr = &syscall.SysProcAttr{Setpgid: true}
	cmd.Cancel = func() error { return syscall.Kill(-cmd.Process.Pid, syscall.SIGKILL) }
}
