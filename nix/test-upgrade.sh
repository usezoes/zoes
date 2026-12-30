# Exercise the installed launcher without a display or a user bus.
set -eu
export HOME="$PWD/home" XDG_CONFIG_HOME="$PWD/config" XDG_DATA_HOME="$PWD/data"
id=dev.mingo.anywhere
menu=$XDG_DATA_HOME/applications/$id.desktop
login=$XDG_CONFIG_HOME/autostart/$id.desktop
unit=$XDG_CONFIG_HOME/systemd/user/$id.pocketd.service
mkdir -p "$(dirname "$menu")" "$(dirname "$unit")" "$(dirname "$login")"
old=/nix/store/00000000000000000000000000000000-zoes-0.1.108/lib/zoes
echo "Exec=\"$old/pocket-desktop\"" > "$menu"
echo 'Name=My workspace' >> "$menu"
echo "ExecStart=\"$old/pocketd\" serve" > "$unit"
echo 'Environment="POCKET_HOME=/custom"' >> "$unit"

systemctl() {
    echo "$*" >> actions
    if [[ $2 == is-active ]]; then
        [[ -z ${inactive:-} ]] || return 3
        return 0
    fi
    if [[ $2 == restart && ${pauseRestart:-} ]]; then
        touch restarting
        wait_for release || exit 1
    fi
    [[ $2 != restart || -z ${failRestart:-} ]]
}

wait_for() {
    for _ in {1..200}; do
        [[ -e $1 ]] && return 0
        sleep 0.02
    done
    return 1
}

# Simulate the release overwriting autostart after the wrapper hands off.
exec() {
    test "$1" = "$zoes/lib/zoes/pocket-desktop"
    test "$XDG_DATA_HOME" = "$PWD/data/zoes"
    test "$XDG_DATA_DIRS" != "${XDG_DATA_DIRS#"$PWD/data:"}"
    echo handoff >> handoffs
    if [[ ${testLogin:-} ]]; then
        echo "Exec=\"$1\"" > "$login"
        for _ in {1..100}; do
            grep -Fxq "Exec=$testLogin" "$login" && return 0
            sleep 0.02
        done
        cat "$login"
        return 1
    fi
}

launcher=$zoes/bin/zoes-desktop
probe="--user is-active --quiet $id.pocketd.service"
restart="--user restart $id.pocketd.service"
if (failRestart=1; source "$launcher"); then exit 1; fi
printf '%s\n' "$probe" '--user daemon-reload' "$restart" '--user daemon-reload' \
    "--user start $id.pocketd.service" | diff - actions
grep -F "$old/pocketd" "$unit"
: > actions
if (inactive=1; failRestart=1; source "$launcher"); then exit 1; fi
printf '%s\n' "$probe" '--user daemon-reload' "$restart" '--user daemon-reload' \
    "--user stop $id.pocketd.service" | diff - actions
grep -F "$old/pocketd" "$unit"
grep -Fx "Exec=$launcher" "$menu"
: > actions
sed -i "s#^Exec=.*#Exec=${old%/lib/zoes}/bin/zoes-desktop#" "$menu"
(testLogin=$launcher; source "$launcher")
grep -Fx "Exec=$launcher" "$menu"
grep -Fx 'Name=My workspace' "$menu"
mkdir profile
ln -s "$launcher" profile/zoes-desktop
(PATH="$PWD/profile:$PATH"; source "$launcher")
grep -Fx 'Exec=zoes-desktop' "$menu"
grep -Fx "ExecStart=\"$zoes/lib/zoes/pocketd\" serve" "$unit"
grep -Fx 'Environment="POCKET_HOME=/custom"' "$unit"
printf '%s\n' "$probe" '--user daemon-reload' "$restart" | diff - actions

echo "ExecStart=\"${old/0.1.108/999.0.0}/pocketd\" serve" > "$unit"
: > actions
(source "$launcher")
grep -Fx "Exec=$launcher" "$menu"
grep -F '999.0.0' "$unit"
test ! -s actions

# Switch the profile after the launcher has selected its menu command.
(
    PATH="$PWD/profile:$PATH"
    set -T
    trap 'if [[ ${FUNCNAME[0]:-} == repair_entry ]]; then
        trap - RETURN
        ln -sfn /dev/null profile/zoes-desktop
    fi' RETURN
    source "$launcher"
)
test profile/zoes-desktop -ef /dev/null
grep -F '999.0.0' "$unit"
test ! -s actions
ln -sfn "$launcher" profile/zoes-desktop

# A profile rollback deliberately selects the older desktop and daemon.
(PATH="$PWD/profile:$PATH"; source "$launcher")
grep -Fx "ExecStart=\"$zoes/lib/zoes/pocketd\" serve" "$unit"
printf '%s\n' "$probe" '--user daemon-reload' "$restart" | diff - actions
: > actions
echo 'Exec=/custom/desktop' > "$menu"
echo 'ExecStart=/custom/pocketd serve' > "$unit"
(source "$launcher")
test ! -s actions
grep -Fx 'Exec=/custom/desktop' "$menu"
grep -Fx 'ExecStart=/custom/pocketd serve' "$unit"
test "$(wc -l < handoffs)" = 6

# A second launcher must wait for the failed restart to roll back, then
# migrate the restored unit itself before handing off to the desktop.
echo "ExecStart=\"$old/pocketd\" serve" > "$unit"
(pauseRestart=1; failRestart=1; source "$launcher") &
first=$!
wait_for restarting
(source "$launcher") &
second=$!
sleep 0.2
touch release
if wait "$first"; then exit 1; fi
wait "$second"
grep -Fx "ExecStart=\"$zoes/lib/zoes/pocketd\" serve" "$unit"
test "$(wc -l < handoffs)" = 7
touch "$out"
