package mic

import (
	"bytes"
	"context"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"strconv"
	"testing"
	"time"
)

const chunk = 2 * Rate / 10

func TestMain(m *testing.M) {
	if len(os.Args) > 1 && os.Args[1] == "record-mic" {
		fakeRecorder()
		return
	}
	os.Exit(m.Run())
}

// $ZOES_FAKE_MIC is "speech", "slow" to give its last sound, "silence", "none", or "unplugged". $ZOES_FAKE_BEAT is rewritten while the recorder lives.
func fakeRecorder() {
	mode := os.Getenv("ZOES_FAKE_MIC")
	if mode == "none" {
		fmt.Fprintln(os.Stderr, "ALSA lib noise\npocketd: no device")
		os.Exit(1)
	}
	sound := make([]byte, chunk)
	if mode != "silence" {
		sound = bytes.Repeat([]byte{7}, chunk)
	}
	stopped := make(chan struct{})
	go func() {
		io.Copy(io.Discard, os.Stdin)
		close(stopped)
	}()
	for n := 0; ; n++ {
		if beat := os.Getenv("ZOES_FAKE_BEAT"); beat != "" {
			os.WriteFile(beat, []byte(strconv.Itoa(n)), 0o600)
		}
		os.Stdout.Write(sound)
		if mode == "unplugged" {
			return
		}
		select {
		case <-stopped:
			if mode == "slow" {
				time.Sleep(300 * time.Millisecond)
			}
			if mode == "speech" || mode == "slow" {
				os.Stdout.Write(bytes.Repeat([]byte{9}, chunk))
			}
			return
		case <-time.After(5 * time.Millisecond):
		}
	}
}

func newRecorder(t *testing.T, mode string) *Recorder {
	t.Helper()
	exe, err := os.Executable()
	if err != nil {
		t.Fatal(err)
	}
	t.Setenv("ZOES_FAKE_MIC", mode)
	r := NewRecorder(exe, "record-mic")
	t.Cleanup(r.Cancel)
	return r
}

func startRecorder(t *testing.T, r *Recorder) {
	t.Helper()
	if err := r.Start(t.Context()); err != nil {
		t.Fatal(err)
	}
}

func eventually(t *testing.T, what string, ok func() bool) {
	t.Helper()
	for end := time.Now().Add(5 * time.Second); time.Now().Before(end); time.Sleep(5 * time.Millisecond) {
		if ok() {
			return
		}
	}
	t.Fatalf("never saw %s", what)
}

func TestTheSoundIsHandedOverOnceAndStoppingGivesTheRestToItsLastSound(t *testing.T) {
	r := newRecorder(t, "speech")
	startRecorder(t, r)
	var all []byte
	eventually(t, "a second of sound", func() bool {
		pcm, err := r.Heard()
		if err != nil {
			t.Fatal(err)
		}
		all = append(all, pcm...)
		return len(all) >= 10*chunk
	})
	rest, err := r.Stop()
	if err != nil {
		t.Fatal(err)
	}
	all = append(all, rest...)
	if len(rest) == 0 || all[len(all)-1] != 9 || len(all)%chunk != 0 || bytes.Count(all, []byte{9}) != chunk {
		t.Fatalf("%d bytes, the last %d", len(all), all[len(all)-1])
	}
	if _, err := r.Heard(); err != ErrNotRecording {
		t.Fatal(err)
	}
}

func TestARecordingStoppedJustBeforeItWouldLapseKeepsItsLastSound(t *testing.T) {
	r := newRecorder(t, "slow")
	r.t.unheard, r.t.flush = 100*time.Millisecond, 5*time.Second
	startRecorder(t, r)
	pcm, err := r.Stop()
	if err != nil || bytes.Count(pcm, []byte{9}) != chunk {
		t.Fatalf("%d bytes of the last sound, %v", bytes.Count(pcm, []byte{9}), err)
	}
}

func TestOnlyOneRecordingRunsAtATime(t *testing.T) {
	r := newRecorder(t, "speech")
	startRecorder(t, r)
	if err := r.Start(t.Context()); err != ErrBusy {
		t.Fatal(err)
	}
	r.Cancel()
	startRecorder(t, r)
}

func TestARecordingOfNothingButSilenceSaysToCheckTheMicrophone(t *testing.T) {
	r := newRecorder(t, "silence")
	startRecorder(t, r)
	if _, err := r.Stop(); err != errSilent {
		t.Fatal(err)
	}
}

func TestAMachineWithNoMicrophoneSaysWhatTheRecorderSaid(t *testing.T) {
	r := newRecorder(t, "none")
	if err := r.Start(t.Context()); err == nil || err.Error() != "Couldn't record from the microphone: no device" {
		t.Fatal(err)
	}
	if err := r.Start(t.Context()); err == ErrBusy {
		t.Fatal("a failed start kept the microphone")
	}
}

func TestAMicrophonePulledOutGivesItsLastSoundThenSaysSo(t *testing.T) {
	r := newRecorder(t, "unplugged")
	startRecorder(t, r)
	n := 0
	eventually(t, "an error", func() bool {
		pcm, err := r.Heard()
		n += len(pcm)
		return err != nil
	})
	if n != chunk {
		t.Fatalf("%d bytes", n)
	}
}

func TestARecordingNobodyCollectsTurnsTheMicrophoneOff(t *testing.T) {
	beat := filepath.Join(t.TempDir(), "beat")
	t.Setenv("ZOES_FAKE_BEAT", beat)
	r := newRecorder(t, "speech")
	r.t.unheard = 50 * time.Millisecond
	startRecorder(t, r)
	eventually(t, "the recorder gone", func() bool {
		was, _ := os.ReadFile(beat)
		time.Sleep(60 * time.Millisecond)
		now, _ := os.ReadFile(beat)
		return bytes.Equal(was, now)
	})
	if _, err := r.Heard(); err != ErrNotRecording {
		t.Fatal(err)
	}
}

func TestAStartWhoseClientLeftRecordsNothing(t *testing.T) {
	r := newRecorder(t, "speech")
	ctx, cancel := context.WithCancel(t.Context())
	cancel()
	if err := r.Start(ctx); err != errCancelled {
		t.Fatal(err)
	}
	startRecorder(t, r)
}
