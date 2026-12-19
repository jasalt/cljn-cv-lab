(ns cvlab.imgui-deps
  (:require [babashka.fs :as fs]
            [babashka.process :as p]
            [cvlab.env :as env]))

(def root "target/deps/imgui")

(def sources
  ["imgui.cpp" "imgui_draw.cpp" "imgui_tables.cpp" "imgui_widgets.cpp" "imgui_demo.cpp"
   "misc/cpp/imgui_stdlib.cpp" "backends/imgui_impl_glfw.cpp" "backends/imgui_impl_opengl2.cpp"])

(defn- source
  "Dear ImGui sources pinned by the flake input `imgui` (exported by `nix develop`)."
  []
  (let [src (System/getenv "CVLAB_IMGUI_SRC")]
    (when-not (and src (fs/exists? (fs/path src "imgui.h")))
      (throw (ex-info "Dear ImGui sources not found; run inside 'nix develop'" {:path src})))
    src))

(defn- link! [path target]
  (cond
    (fs/sym-link? path) (fs/delete path)          ; never follow into the store
    (fs/exists? path) (fs/delete-tree path))      ; old git checkout
  (fs/create-sym-link path target))

(defn build! []
  (env/check!)
  (let [stamp (str root "/stamp.edn")
        lib "lib/libcvlab_imgui.so"
        compiler (or (System/getenv "CXX") "clang++")
        flags (into ["-std=c++20" "-O2" "-fPIC" "-shared" "-Isrc"] (env/pkg "--cflags" "--libs" "glfw3" "gl"))
        src (source)
        config (pr-str {:imgui src :compiler compiler :flags flags :sources sources})]
    (when-not (and (fs/exists? stamp) (= config (slurp stamp))
                   (fs/exists? (fs/path root lib)) (fs/exists? (fs/path root "include/imgui.h")))
      (fs/create-dirs (fs/path root "lib"))
      (link! (fs/path root "src") src)
      (link! (fs/path root "include") "src")
      (println "Building Dear ImGui from" src)
      (apply p/shell {:dir root} compiler "-o" (str lib ".tmp")
             (concat (map #(str "src/" %) sources) flags))
      (fs/move (fs/path root (str lib ".tmp")) (fs/path root lib) {:replace-existing true})
      (spit stamp config))))
