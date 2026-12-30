{
  lib,
  stdenvNoCC,
  runtimeShell,
  gnused,
  coreutils,
  util-linux,
  inotify-tools,
  fetchurl,
  autoPatchelfHook,
  makeDesktopItem,
  copyDesktopItems,
  alsa-lib,
  at-spi2-core,
  cairo,
  cups,
  dbus,
  expat,
  glib,
  libgbm,
  libGL,
  libx11,
  libxcb,
  libxcomposite,
  libxdamage,
  libxext,
  libxfixes,
  libxkbcommon,
  libxrandr,
  nspr,
  nss,
  pango,
  stdenv,
  udev,
  vulkan-loader,
  wayland,
}:
stdenvNoCC.mkDerivation (finalAttrs: {
  pname = "zoes";
  version = "0.1.109";
  src = fetchurl {
    url = "https://github.com/usezoes/zoes/releases/download/v${finalAttrs.version}/Zoes-linux-amd64.tar.gz";
    hash = "sha256-el9qRtusNfSESQNWHm+7Ma1ossTudukSTpIr84epeVI=";
  };

  nativeBuildInputs = [
    autoPatchelfHook
    copyDesktopItems
  ];
  buildInputs = [
    alsa-lib
    at-spi2-core
    cairo
    cups
    dbus
    expat
    glib
    libgbm
    libx11
    libxcb
    libxcomposite
    libxdamage
    libxext
    libxfixes
    libxkbcommon
    libxrandr
    nspr
    nss
    pango
    stdenv.cc.cc.lib
    udev
  ];
  dontStrip = true;
  desktopItems = [
    (makeDesktopItem {
      name = "dev.mingo.anywhere";
      startupWMClass = "dev.mingo.anywhere";
      desktopName = "Zoes";
      exec = "zoes-desktop";
      icon = "zoes";
      categories = [ "Development" ];
    })
  ];
  installPhase = ''
    runHook preInstall
    # The desktop locates pocketd and Chromium relative to its executable.
    mkdir -p "$out/lib/zoes" "$out/bin"
    cp -r pocket-desktop pocketd cef "$out/lib/zoes/"
    substitute ${./launch.sh} "$out/bin/zoes-desktop" \
      --replace-fail "@shell@" "${runtimeShell}" \
      --replace-fail "@out@" "$out" \
      --replace-fail "@store@" "${builtins.storeDir}" \
      --replace-fail "@version@" "${finalAttrs.version}" \
      --replace-fail "@sort@" "${coreutils}/bin/sort" \
      --replace-fail "@flock@" "${lib.getExe' util-linux "flock"}" \
      --replace-fail "@mkdir@" "${coreutils}/bin/mkdir" \
      --replace-fail "@inotify@" "${inotify-tools}/bin/inotifywait" \
      --replace-fail "@sed@" "${gnused}/bin/sed"
    chmod +x "$out/bin/zoes-desktop"
    install -Dm644 ${../packages/desktop/assets/AppIcon.png} "$out/share/icons/hicolor/1024x1024/apps/zoes.png"
    install -Dm644 ${../LICENSE} "$out/share/doc/zoes/LICENSE"
    install -Dm644 ${../NOTICE} "$out/share/doc/zoes/NOTICE"
    install -Dm644 ${../packages/desktop/THIRD_PARTY.md} "$out/share/doc/zoes/THIRD_PARTY.md"
    echo "Modified for NixOS by patching ELF interpreters and library paths." > "$out/share/doc/zoes/MODIFICATIONS"
    runHook postInstall
  '';
  # These libraries are loaded dynamically, so ELF dependency scanning misses them.
  dontAutoPatchelf = true;
  postFixup = ''
    autoPatchelf "$out"
    patchelf --add-rpath "$out/lib/zoes/cef:${
      lib.makeLibraryPath [
        vulkan-loader
        wayland
        libGL
      ]
    }" "$out/lib/zoes/pocket-desktop"
  '';
  meta = {
    description = "Desktop workspace for coding agents";
    homepage = "https://zoes.dev";
    license = lib.licenses.unfree;
    mainProgram = "zoes-desktop";
    platforms = [ "x86_64-linux" ];
  };
})
