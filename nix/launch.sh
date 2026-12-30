#!@shell@
set -eu

app=@out@/lib/zoes
id=dev.mingo.anywhere
unit=$id.pocketd.service
config=${XDG_CONFIG_HOME:-$HOME/.config}
service=$config/systemd/user/$unit
data=${XDG_DATA_HOME:-$HOME/.local/share}
store='@store@/[a-z0-9]{32}-zoes-[0-9.]+/lib/zoes'

# Migrate launchers written by older Nix packages, preserving menu edits.
# Leave other installations and Home Manager symlinks alone.
for entry in "$data/applications/$id.desktop" "$config/autostart/$id.desktop"; do
    [[ -f $entry && ! -L $entry ]] || continue
    pattern="^Exec=\"$store/pocket-desktop\"$"
    while IFS= read -r line; do
        if [[ $line =~ $pattern ]]; then
            @sed@ -E -i "s|$pattern|Exec=zoes-desktop|" "$entry"
            break
        fi
    done < "$entry"
done

# The bundled installer only checks for existence. Preserve POCKET_HOME and
# other unit settings, and restart only when the packaged executable changes.
if [[ -f $service && ! -L $service ]]; then
    pattern="^ExecStart=\"($store/pocketd)\" serve$"
    while IFS= read -r line; do
        if [[ $line =~ $pattern && ${BASH_REMATCH[1]} != "$app/pocketd" ]]; then
            old=${BASH_REMATCH[1]}
            @sed@ -E -i "s|$pattern|ExecStart=\"$app/pocketd\" serve|" "$service"
            if ! systemctl --user daemon-reload || ! systemctl --user restart "$unit"; then
                # Restore the old path so the next launch retries the migration.
                @sed@ -E -i "s|$pattern|ExecStart=\"$old\" serve|" "$service"
                systemctl --user daemon-reload || true
                exit 1
            fi
            break
        fi
    done < "$service"
fi

# The release writes a desktop file pointing at current_exe on every launch.
# Keep it outside the menu search path while retaining access to user data.
export XDG_DATA_HOME="$data/zoes"
export XDG_DATA_DIRS="$data:${XDG_DATA_DIRS:-/usr/local/share:/usr/share}"
exec "$app/pocket-desktop" "$@"
