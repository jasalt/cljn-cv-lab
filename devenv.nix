{ pkgs, inputs, ... }:
let
  qt = pkgs.qt6;
  pluginPrefix = qt.qtbase.qtPluginPrefix;
  jank = inputs.jank.packages.${pkgs.stdenv.system}.default;
in
{
  packages = [
    jank
    qt.qtbase
    qt.qtwayland
    pkgs.opencv     # 4.13 in this pin: V4L2 + ffmpeg videoio, no Qt/GTK highgui
    pkgs.clang      # builds target/libcvlab.so against the same glibc as jank
    pkgs.gcc
    pkgs.pkg-config
    pkgs.babashka
    pkgs.git
    pkgs.glfw
    pkgs.libGL
  ];

  env = {
    # Same flag name as cljn-qt: one glibc, no host-binary patching needed.
    JQT_NIX_ENV = "1";
    # GLVND needs a vendor driver built against the same glibc (also for Xvfb).
    CVLAB_MESA_LIB = "${pkgs.mesa}/lib";
    JANK = "${jank}/bin/jank";
    CVLAB_CASCADES = "${pkgs.opencv}/share/opencv4/haarcascades";
    QT_PLUGIN_PATH = "${qt.qtbase}/${pluginPrefix}:${qt.qtwayland}/${pluginPrefix}";
    FONTCONFIG_FILE = pkgs.makeFontsConf { fontDirectories = [ pkgs.dejavu_fonts ]; };
  };

  scripts.dev.exec = ''
    cd "$DEVENV_ROOT" && exec bb dev "$@"
  '';
  scripts.test.exec = ''
    cd "$DEVENV_ROOT" && exec bb test "$@"
  '';

  enterTest = ''
    bb test
  '';
}
