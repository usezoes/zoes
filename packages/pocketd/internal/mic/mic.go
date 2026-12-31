// Package mic records this machine's default microphone.
package mic

import (
	"errors"
	"io"

	"github.com/gen2brain/malgo"
)

// Rate is the samples a second Record writes.
const Rate = 16000

// backends leaves out miniaudio's null one, which would record silence on a machine with no sound system.
var backends = []malgo.Backend{malgo.BackendWasapi, malgo.BackendDsound, malgo.BackendWinmm, malgo.BackendCoreaudio,
	malgo.BackendPulseaudio, malgo.BackendAlsa, malgo.BackendJack}

// Record writes what the microphone hears to w as mono 16-bit little-endian PCM, until stop ends or w fails.
func Record(w io.Writer, stop io.Reader) error {
	ctx, err := malgo.InitContext(backends, malgo.ContextConfig{}, nil)
	if err != nil {
		return err
	}
	defer ctx.Free()
	defer ctx.Uninit()

	config := malgo.DefaultDeviceConfig(malgo.Capture)
	config.Capture.Format = malgo.FormatS16
	config.Capture.Channels = 1
	config.SampleRate = Rate
	// The device calls back on its audio thread, which mustn't wait on w.
	heard := make(chan []byte, 1024)
	lost := make(chan struct{}, 1)
	device, err := malgo.InitDevice(ctx.Context, config, malgo.DeviceCallbacks{
		Data: func(_, in []byte, _ uint32) {
			select {
			case heard <- append([]byte(nil), in...):
			default:
			}
		},
		Stop: func() {
			select {
			case lost <- struct{}{}:
			default:
			}
		},
	})
	if err != nil {
		return err
	}
	defer device.Uninit()
	if err := device.Start(); err != nil {
		return err
	}

	stopped := make(chan struct{})
	go func() {
		io.Copy(io.Discard, stop)
		close(stopped)
	}()
	for {
		select {
		case b := <-heard:
			if _, err := w.Write(b); err != nil {
				return err
			}
		case <-lost:
			return errors.New("the microphone was disconnected")
		case <-stopped:
			device.Stop()
			for {
				select {
				case b := <-heard:
					if _, err := w.Write(b); err != nil {
						return err
					}
				default:
					return nil
				}
			}
		}
	}
}
