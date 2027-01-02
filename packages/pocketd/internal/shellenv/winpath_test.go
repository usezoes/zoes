package shellenv

import (
	"slices"
	"testing"
)

func TestAWindowsPathGainsOnlyTheFoldersItLacks(t *testing.T) {
	env := []string{"HOME=x", `Path=C:\Windows;C:\Tools\`}
	got := WithFolders(env, []string{`c:\tools`, "", `C:\New`, `C:\New\`})
	if want := []string{"HOME=x", `Path=C:\Windows;C:\Tools\;C:\New`}; !slices.Equal(got, want) {
		t.Errorf("WithFolders = %q, want %q", got, want)
	}
	if env[1] != `Path=C:\Windows;C:\Tools\` {
		t.Errorf("env was changed in place: %q", env)
	}
	if got := WithFolders(env, []string{`C:\Windows`}); !slices.Equal(got, env) {
		t.Errorf("nothing new changed env: %q", got)
	}
}

func TestAnEnvWithNoPathGainsOne(t *testing.T) {
	got := WithFolders([]string{"HOME=x"}, []string{`C:\New`})
	if want := []string{"HOME=x", `Path=C:\New`}; !slices.Equal(got, want) {
		t.Errorf("WithFolders = %q, want %q", got, want)
	}
}

func TestADriveRootIsNotTakenForTheDrivesCurrentFolder(t *testing.T) {
	got := WithFolders([]string{"Path=C:"}, []string{`C:\`, `c:\\`})
	if want := []string{`Path=C:;C:\`}; !slices.Equal(got, want) {
		t.Errorf("WithFolders = %q, want %q", got, want)
	}
}
