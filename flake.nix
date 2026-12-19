{
  description = "Development shell for cljn-cv-lab";

  inputs = {
    jank.url = "git+https://github.com/clojurenative/clojurenative.git?rev=5756c34b441a5349dd72b195f1203588ba2bc859&submodules=1";
    # Keep the JIT, native libraries and graphics driver on one glibc.
    nixpkgs.follows = "jank/nixpkgs";
    # Sources only (flake = false): their own flakes are not evaluated.
    cljn-qt = { url = "github:jasalt/cljn-qt/8318b2c487aa0e99b0680a97ece5ffc4fc4c90c7"; flake = false; };
    jank-imgui = { url = "github:kylc/jank-imgui/424e64152a3828e04c625c75ec8c597fd370245c"; flake = false; };
    imgui = { url = "github:ocornut/imgui/d15966ff6cb48adacaae2f6d40230b4194d8ea70"; flake = false; };
  };

  outputs = { self, nixpkgs, jank, cljn-qt, jank-imgui, imgui }:
    let
      system = "x86_64-linux";
      pkgs = nixpkgs.legacyPackages.${system};
      qt = pkgs.qt6;
      plugins = qt.qtbase.qtPluginPrefix;
      compiler = jank.packages.${system}.default;
    in {
      devShells.${system}.default = pkgs.mkShell {
        packages = [
          compiler
          pkgs.babashka
          pkgs.git
          pkgs.pkg-config
          pkgs.clang
          pkgs.opencv
          qt.qtbase
          qt.qtwayland
          pkgs.glfw
          pkgs.libGL
        ];

        JQT_NIX_ENV = "1";
        JANK = "${compiler}/bin/jank";
        CVLAB_MESA_LIB = "${pkgs.mesa}/lib";
        CVLAB_CASCADES = "${pkgs.opencv}/share/opencv4/haarcascades";
        QT_PLUGIN_PATH = "${qt.qtbase}/${plugins}:${qt.qtwayland}/${plugins}";
        FONTCONFIG_FILE = pkgs.makeFontsConf { fontDirectories = [ pkgs.dejavu_fonts ]; };
        CVLAB_IMGUI_SRC = "${imgui}";

        # Pinned sources unless the caller points at a local checkout.
        shellHook = ''
          export CLJN_QT_SRC="''${CLJN_QT_SRC:-${cljn-qt}/src}"
          export JANK_IMGUI_SRC="''${JANK_IMGUI_SRC:-${jank-imgui}/src}"
        '';
      };
    };
}
