{
  description = "Zoes desktop for Linux";
  inputs.nixpkgs.url = "github:NixOS/nixpkgs/nixos-unstable";

  outputs =
    { nixpkgs, ... }:
    let
      system = "x86_64-linux";
      pkgs = import nixpkgs {
        inherit system;
        config.allowUnfreePredicate = pkg: nixpkgs.lib.getName pkg == "zoes";
      };
      zoes = pkgs.callPackage ./nix/package.nix { };
    in
    {
      packages.${system} = {
        inherit zoes;
        default = zoes;
      };
      checks.${system} = {
        upgrade = pkgs.runCommand "zoes-upgrade-test" { inherit zoes; } (
          builtins.readFile ./nix/test-upgrade.sh
        );
        desktop = pkgs.runCommand "zoes-smoke-test" { } ''
          ${zoes}/lib/zoes/pocketd --version | grep -Fx "pocketd ${zoes.version}"
          # Resolve the browser as the desktop does, without opening a display.
          LD_TRACE_LOADED_OBJECTS=1 LD_PRELOAD=libcef.so ${zoes}/lib/zoes/pocket-desktop > libraries
          grep -F "libcef.so => ${zoes}/lib/zoes/cef/libcef.so" libraries
          if grep -F "not found" libraries; then exit 1; fi
          touch "$out"
        '';
      };
      devShells.${system}.default = pkgs.mkShell {
        packages = with pkgs; [
          cargo
          rustc
          rustfmt
          clippy
          go
          zig
          clang
          cmake
          ninja
          pkg-config
          git
        ];
        buildInputs = with pkgs; [
          alsa-lib
          dbus
          fontconfig
          freetype
          libdrm
          libGL
          libgbm
          libxkbcommon
          libx11
          libxcb
          libxi
          libxrandr
          openssl
          vulkan-loader
          vulkan-headers
          wayland
          zstd
        ];
        LIBCLANG_PATH = "${pkgs.libclang.lib}/lib";
      };
    };
}
