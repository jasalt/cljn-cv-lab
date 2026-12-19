{
  description = "Development shell for cljn-cv-lab";

  inputs = {
    jank.url = "git+https://github.com/clojurenative/clojurenative.git?rev=5756c34b441a5349dd72b195f1203588ba2bc859&submodules=1";
    # Keep the JIT, native libraries and graphics driver on one glibc.
    nixpkgs.follows = "jank/nixpkgs";
  };

  outputs = { self, nixpkgs, jank }:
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
      };
    };
}
