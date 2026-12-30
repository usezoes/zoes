#!@shell@
set -eu

app=@out@/lib/zoes
id=dev.mingo.anywhere
unit=$id.pocketd.service
config=${XDG_CONFIG_HOME:-$HOME/.config}
service=$config/systemd/user/$unit
data=${XDG_DATA_HOME:-$HOME/.local/share}
store='@store@/[a-z0-9]{32}-zoes-([0-9.]+)'
wrapper=@out@/bin/zoes-desktop
command=$wrapper
profile=$(type -P zoes-desktop || true)
if [[ $profile && $profile != @store@/* && $profile -ef $wrapper ]]; then
    command=zoes-desktop
fi

# Only change generated commands. Keep menu customizations and symlinks.
repair_entry() {
    local entry=$1 line pattern
    [[ -f $entry && ! -L $entry ]] || return 0
    pattern="^Exec=(zoes-desktop|\"?$store/(lib/zoes/pocket-desktop|bin/zoes-desktop)\"?)$"
    # A running desktop may only repair its own startup rewrite.
    if [[ ${2:-} == live ]]; then
        pattern="^Exec=\\\"$app/pocket-desktop\\\"$"
    fi
    while IFS= read -r line; do
        if [[ $line =~ $pattern && $line != "Exec=$command" ]]; then
            @sed@ -E -i "s#$pattern#Exec=$command#" "$entry"
            break
        fi
    done < "$entry"
}

autostart=$config/autostart/$id.desktop
repair_entry "$data/applications/$id.desktop"
repair_entry "$autostart"

# The bundled installer only checks for existence. Preserve POCKET_HOME and
# other unit settings, and restart only when the packaged executable changes.
migrate_service() {
    local pattern line old version restore
    # sed replaces the unit inode. Lock a stable sibling through rollback.
    @flock@ -x 9
    [[ -f $service && ! -L $service ]] || return 0
    pattern="^ExecStart=\"($store/lib/zoes/pocketd)\" serve$"
    while IFS= read -r line; do
        if [[ $line =~ $pattern && ${BASH_REMATCH[1]} != "$app/pocketd" ]]; then
            old=${BASH_REMATCH[1]}
            # A stale absolute launcher must never downgrade a newer service.
            version=${BASH_REMATCH[2]}
            if [[ $version == @version@ && $profile && $profile -ef ${old%/lib/zoes/pocketd}/bin/zoes-desktop ]]; then
                break
            fi
            # A profile can intentionally roll back. A direct store launch cannot.
            if [[ $command != zoes-desktop || ! $profile -ef $wrapper ]] &&
                ! printf "%s\n" "$version" "@version@" | @sort@ -VC; then
                break
            fi
            if systemctl --user is-active --quiet "$unit"; then
                restore=start
            elif [[ $? == 3 ]]; then
                # Cancel any pending Restart=always retry on rollback.
                restore=stop
            else
                return 1
            fi
            @sed@ -E -i "s|$pattern|ExecStart=\"$app/pocketd\" serve|" "$service"
            if ! systemctl --user daemon-reload || ! systemctl --user restart "$unit"; then
                # Restore the old path so the next launch retries the migration.
                @sed@ -E -i "s|$pattern|ExecStart=\"$old\" serve|" "$service"
                # A failed restart may have already stopped the previous daemon.
                if systemctl --user daemon-reload; then
                    systemctl --user "$restore" "$unit"
                fi
                exit 1
            fi
            break
        fi
    done < "$service"
}
if [[ -f $service && ! -L $service ]]; then
    migrate_service 9>>"$service.lock"
fi

# The prebuilt desktop writes current_exe again on startup and when the
# login preference changes. Watch only its file, for this process's lifetime.
watch_login() {
    local event

    monitor=$!
    trap 'kill "$monitor" 2>/dev/null || true' EXIT
    while kill -0 "$parent" 2>/dev/null; do
        if IFS= read -r -t 2 event; then
            # Also check once when the watch is ready, in case startup raced it.
            if [[ $event == "$id.desktop" || $event == 'Watches established.' ]]; then
                repair_entry "$autostart" live
            fi
        elif (( $? <= 128 )); then
            break
        fi
    done
}
@mkdir@ -p "$config/autostart"
parent=$BASHPID
watch_login < <(LC_ALL=C @inotify@ -m -e close_write --format '%f' "$config/autostart" 2>&1) >/dev/null 2>&1 &

# The release writes a desktop file pointing at current_exe on every launch.
# Keep it outside the menu search path while retaining access to user data.
export XDG_DATA_HOME="$data/zoes"
export XDG_DATA_DIRS="$data:${XDG_DATA_DIRS:-/usr/local/share:/usr/share}"
exec "$app/pocket-desktop" "$@"
