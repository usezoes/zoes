package wsserver

import (
	"context"
	"encoding/json"
	"errors"
	"slices"

	"github.com/coder/websocket"
	"pocketd/internal/appsettings"
	"pocketd/internal/peer"
	"pocketd/internal/proto"
)

// ownerOnSocket says whether the owner is connected through this computer's socket, not over the network.
func (c *conn) ownerOnSocket() bool {
	_, local := peer.From(c.ctx)
	return local && c.direct == nil && browserOwner(c.who, c.ctx)
}

func (c *conn) helloSettings() {
	if c.s.AppSettings == nil || c.clientID != proto.ClientDesktop || !slices.Contains(c.caps, proto.CapDesktopSettings) {
		if c.stopAppSettings != nil {
			c.stopAppSettings()
			c.stopAppSettings, c.appSettings = nil, nil
		}
		return
	}
	if c.appSettings != nil {
		return
	}
	c.appSettings = &appsettings.Desktop{Done: c.ctx.Done(), Send: func(ctx context.Context, request proto.SettingRequest) error {
		raw, err := json.Marshal(request)
		if err != nil {
			return err
		}
		return c.ws.Write(ctx, websocket.MessageText, raw)
	}}
	c.stopAppSettings = c.s.AppSettings.Connect(c.appSettings)
}

func (c *conn) settingVerb(m proto.ClientMessage) error {
	if c.s.AppSettings == nil {
		return errors.New("Settings are off")
	}
	if m.Type == "setting.result" {
		if c.appSettings == nil {
			return errors.New("This connection takes no setting requests")
		}
		c.s.AppSettings.Answer(c.appSettings, *m.SettingResult)
		c.send(proto.NewAck(m.ID))
		return nil
	}
	if !c.ownerOnSocket() {
		return errors.New("Settings change only from the computer they are on")
	}
	go func() {
		settings, err := c.s.AppSettings.Ask(c.ctx, proto.SettingRequest{Op: m.SettingOp, Key: m.Key, Value: m.Value})
		if err != nil {
			c.send(proto.NewError(m.ID, err.Error()))
			return
		}
		c.send(proto.NewSettingResult(m.ID, settings))
	}()
	return nil
}
