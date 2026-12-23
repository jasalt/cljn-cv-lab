{
  description = "Development shell for cljn-cv-lab";

  inputs = {
    # Upstream main, unpatched; the outputs add one compiler flag on macOS.
    jank.url = "git+https://github.com/clojurenative/clojurenative.git?ref=main&submodules=1";
    # Keep the JIT, native libraries and Qt on one C library.
    nixpkgs.follows = "jank/nixpkgs";
    # Sources only (flake = false): local siblings, which carry the macOS
    # fixes (framework flags, first-use registries).
    cljn-qt = { url = "git+file:../cljn-qt"; flake = false; };
    jank-imgui = { url = "git+file:../jank-imgui"; flake = false; };
    # Datastar SDK and HTTP server for the web shell.
    cljn-datastar = { url = "github:jasalt/cljn-datastar"; flake = false; };
    imgui = { url = "github:ocornut/imgui/d15966ff6cb48adacaae2f6d40230b4194d8ea70"; flake = false; };
  };

  outputs = { self, nixpkgs, jank, cljn-qt, jank-imgui, imgui, cljn-datastar }:
    let
      systems = [ "x86_64-linux" "aarch64-linux" "aarch64-darwin" "x86_64-darwin" ];
      forAllSystems = f: nixpkgs.lib.genAttrs systems (system: f system);
    in
    {
      devShells = forAllSystems (system:
        let
          pkgs = nixpkgs.legacyPackages.${system};
          isLinux = pkgs.stdenv.hostPlatform.isLinux;
          qt = pkgs.qt6;
          plugins = qt.qtbase.qtPluginPrefix;
          # Unmodified upstream source. On macOS, Nix's libc++ headers otherwise
          # leave future threads unknown to the GC, which aborts. Drop the flag
          # once this is fixed: https://github.com/clojurenative/clojurenative/issues/1276
          compiler = jank.packages.${system}.default.overrideAttrs (old:
            pkgs.lib.optionalAttrs (!isLinux) {
              NIX_CFLAGS_COMPILE = toString [
                (old.NIX_CFLAGS_COMPILE or "")
                "-D_LIBCPP_REMOVE_TRANSITIVE_INCLUDES"
              ];
            });
          qtLibdir = "${qt.qtbase}/lib";
          # Qt on macOS recurses into its own include_next shims when the bare
          # include dir is on -I; expose module Headers under their canonical
          # names instead. jank honors the -I from JANK_EXTRA_FLAGS.
          qtCompat = pkgs.runCommand "cvlab-qt-compat" { }
            (pkgs.lib.concatMapStringsSep "\n"
              (m: "mkdir -p $out/include && ln -sfn ${qtLibdir}/${m}.framework/Headers $out/include/${m}")
              [ "QtCore" "QtGui" "QtWidgets" ]);
        in
        {
          default = pkgs.mkShell {
            packages = [
              compiler
              pkgs.babashka
              pkgs.git
              pkgs.pkg-config
              pkgs.clang
              pkgs.opencv
              qt.qtbase
              pkgs.glfw
              pkgs.libevent
              # timeout(1) for the test harness on macOS.
              pkgs.coreutils
            ] ++ pkgs.lib.optionals isLinux [
              qt.qtwayland
              pkgs.libGL
              pkgs.mesa
            ];

            JQT_NIX_ENV = "1";
            JANK = "${compiler}/bin/jank";
            CVLAB_CASCADES = "${pkgs.opencv}/share/opencv4/haarcascades";
            QT_PLUGIN_PATH = "${qt.qtbase}/${plugins}"
              + pkgs.lib.optionalString isLinux ":${qt.qtwayland}/${plugins}";
            CVLAB_IMGUI_SRC = "${imgui}";

            # Pinned sources unless the caller points at a local checkout.
            shellHook = ''
              export CLJN_QT_SRC="''${CLJN_QT_SRC:-${cljn-qt}/src}"
              export JANK_IMGUI_SRC="''${JANK_IMGUI_SRC:-${jank-imgui}/src}"
              export CLJN_DATASTAR_SRC="''${CLJN_DATASTAR_SRC:-${cljn-datastar}/src}"
            '' + pkgs.lib.optionalString isLinux ''
              export CVLAB_MESA_LIB="${pkgs.mesa}/lib"
              export FONTCONFIG_FILE=${pkgs.makeFontsConf { fontDirectories = [ pkgs.dejavu_fonts ]; }}
            '' + pkgs.lib.optionalString (!isLinux) ''
              export JANK_EXTRA_FLAGS="-I${qtCompat}/include -F${qtLibdir}"
            '';
          };
        });
    };
}
