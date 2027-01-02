package main

import (
	"context"
	"encoding/json"
	"flag"
	"fmt"
	"io"
	"slices"
	"strings"
	"text/tabwriter"

	"pocketd/internal/appsettings"
	"pocketd/internal/config"
	"pocketd/internal/proto"
)

func settings(req proto.SettingRequest) ([]proto.Setting, error) {
	c, err := dialClient(context.Background(), config.Sock())
	if err != nil {
		return nil, err
	}
	defer c.close()
	m := map[string]any{"type": "setting.request", "op": req.Op}
	if req.Op != proto.SettingList {
		m["key"] = req.Key
	}
	if req.Op == proto.SettingSet {
		m["value"] = req.Value
	}
	raw, err := c.call("setting.result", m)
	if err != nil {
		return nil, err
	}
	var r proto.SettingResult
	err = json.Unmarshal(raw, &r)
	return r.Settings, err
}

func settingListCmd(flags *flag.FlagSet, args []string, w io.Writer) error {
	asJSON := flags.Bool("json", false, "")
	words, err := positional(flags, args)
	if err != nil {
		return err
	}
	all, err := settings(proto.SettingRequest{Op: proto.SettingList})
	if err != nil {
		return err
	}
	list := appsettings.Find(all, strings.Join(words, " "))
	if *asJSON {
		return printJSON(w, list)
	}
	tw := tabwriter.NewWriter(w, 0, 4, 2, ' ', 0)
	for _, s := range list {
		fmt.Fprintf(tw, "%s\t%s\t%s\n", s.Key, s.Value, s.Label)
	}
	return tw.Flush()
}

func settingGetCmd(flags *flag.FlagSet, args []string, w io.Writer) error {
	asJSON := flags.Bool("json", false, "")
	pos, err := positional(flags, args)
	if err != nil || len(pos) != 1 {
		return errUsage
	}
	all, err := settings(proto.SettingRequest{Op: proto.SettingList})
	if err != nil {
		return err
	}
	i := slices.IndexFunc(all, func(s proto.Setting) bool { return s.Key == pos[0] })
	if i < 0 {
		return fmt.Errorf("no setting has the key %q; see zoes setting list", pos[0])
	}
	if *asJSON {
		return printJSON(w, all[i])
	}
	_, err = fmt.Fprintln(w, all[i].Value)
	return err
}

// settingSetCmd takes no flags, so a value may start with a dash, as agent arguments do.
func settingSetCmd(args []string, w io.Writer) error {
	if len(args) != 2 {
		return errUsage
	}
	return changeSetting(proto.SettingRequest{Op: proto.SettingSet, Key: args[0], Value: args[1]}, w)
}

func settingResetCmd(flags *flag.FlagSet, args []string, w io.Writer) error {
	pos, err := positional(flags, args)
	if err != nil || len(pos) != 1 {
		return errUsage
	}
	return changeSetting(proto.SettingRequest{Op: proto.SettingReset, Key: pos[0]}, w)
}

func changeSetting(req proto.SettingRequest, w io.Writer) error {
	changed, err := settings(req)
	if err != nil {
		return err
	}
	for _, s := range changed {
		if _, err := fmt.Fprintf(w, "%s = %s\n", s.Key, s.Value); err != nil {
			return err
		}
	}
	return nil
}
