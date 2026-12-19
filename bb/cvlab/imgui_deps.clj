(ns cvlab.imgui-deps
  (:require [babashka.fs :as fs]
            [babashka.process :as p]
            [clojure.string :as str]
            [cvlab.env :as env]))

(def revision "d15966ff6cb48adacaae2f6d40230b4194d8ea70") ; commons imgui-sys/lib/imgui

(def root "target/deps/imgui")

(def sources
  ["imgui.cpp" "imgui_draw.cpp" "imgui_tables.cpp" "imgui_widgets.cpp" "imgui_demo.cpp"
   "misc/cpp/imgui_stdlib.cpp" "backends/imgui_impl_glfw.cpp" "backends/imgui_impl_opengl2.cpp"])

(defn- checkout! []
  (let [src (str root "/src")
        local "../commons/imgui-sys/lib/imgui"
        repo (if (and (fs/exists? (fs/path local ".git"))
                      (= revision (str/trim (:out (p/shell {:out :string} "git" "-C" local "rev-parse" "HEAD")))))
               (str (fs/canonicalize local))
               "https://github.com/ocornut/imgui.git")]
    (p/shell "git" "init" "-q" src)
    (when-not (zero? (:exit (p/shell {:continue true :err :string} "git" "-C" src "cat-file" "-e" revision)))
      (p/shell "git" "-C" src "fetch" "--depth=1" repo revision))
    (p/shell "git" "-C" src "checkout" "-q" "--detach" revision)))

(defn build! []
  (env/check!)
  (let [stamp (str root "/stamp.edn")
        lib "lib/libcvlab_imgui.so"
        compiler (or (System/getenv "CXX") "clang++")
        flags (into ["-std=c++20" "-O2" "-fPIC" "-shared" "-Isrc"] (env/pkg "--cflags" "--libs" "glfw3" "gl"))
        config (pr-str {:imgui revision :compiler compiler :flags flags :sources sources})]
    (when-not (and (fs/exists? stamp) (= config (slurp stamp))
                   (fs/exists? (fs/path root lib)) (fs/exists? (fs/path root "include/imgui.h")))
      (checkout!)
      (fs/create-dirs (fs/path root "lib"))
      (when-not (fs/exists? (fs/path root "include"))
        (fs/create-sym-link (fs/path root "include") "src"))
      (println "Building Dear ImGui" revision)
      (apply p/shell {:dir root} compiler "-o" (str lib ".tmp")
             (concat (map #(str "src/" %) sources) flags))
      (fs/move (fs/path root (str lib ".tmp")) (fs/path root lib) {:replace-existing true})
      (spit stamp config))))
