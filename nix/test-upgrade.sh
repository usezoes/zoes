# Exercise the installed launcher without a display or a user bus.
set -eu
export HOME="$PWD/home" XDG_CONFIG_HOME="$PWD/config" XDG_DATA_HOME="$PWD/data"
id=dev.mingo.anywhere
menu=$XDG_DATA_HOME/applications/$id.desktop
unit=$XDG_CONFIG_HOME/systemd/user/$id.pocketd.service
mkdir -p "$(dirname "$menu")" "$(dirname "$unit")"
old=/nix/store/00000000000000000000000000000000-zoes-0.1.108/lib/zoes
echo "Exec=\"$old/pocket-desktop\"" > "$menu"
echo "ExecStart=\"$old/pocketd\" serve" > "$unit"
echo 'Environment="POCKET_HOME=/custom"' >> "$unit"

systemctl() {
    echo "$*" >> actions
    [[ $2 != restart || -z ${failRestart:-} ]]
}

# Replace only the final handoff to the graphical process.
exec() {
    test "$1" = "$zoes/lib/zoes/pocket-desktop"
    test "$XDG_DATA_HOME" = "$PWD/data/zoes"
    test "$XDG_DATA_DIRS" != "${XDG_DATA_DIRS#"$PWD/data:"}"
}

launcher=$zoes/bin/zoes-desktop
if (failRestart=1; source "$launcher"); then exit 1; fi
grep -F "$old/pocketd" "$unit"
: > actions
(source "$launcher")
(source "$launcher")
grep -Fx 'Exec=zoes-desktop' "$menu"
grep -Fx "ExecStart=\"$zoes/lib/zoes/pocketd\" serve" "$unit"
grep -Fx 'Environment="POCKET_HOME=/custom"' "$unit"
printf '%s\n' '--user daemon-reload' "--user restart $id.pocketd.service" | diff - actions

echo 'Exec=/custom/desktop' > "$menu"
echo 'ExecStart=/custom/pocketd serve' > "$unit"
: > actions
(source "$launcher")
test ! -s actions
grep -Fx 'Exec=/custom/desktop' "$menu"
grep -Fx 'ExecStart=/custom/pocketd serve' "$unit"
touch "$out"
