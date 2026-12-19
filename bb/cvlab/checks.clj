(ns cvlab.checks
  (:require [babashka.fs :as fs]
            [clojure.string :as str]))

(def core-forbidden
  #"\b(?:cljn-qt|imgui|cvlab\.(?:qt|imgui)|QImage|QString|jqt)\b|[<\"](?:cljn_qt/|Q[A-Z]|imgui|GLFW/|GL/)")

(defn violations [files pattern]
  (for [file files
        [i line] (map-indexed vector (str/split-lines (slurp (str file))))
        :let [match (re-find pattern line)]
        :when match]
    (str file ":" (inc i) ": forbidden dependency: " (str/trim match))))

(defn boundary! []
  (let [core (concat (fs/glob "src/cvlab" "*.jank") (fs/glob "test/cvlab" "*.jank")
                     ["native/cvlab/cvlab.cpp" "native/cvlab/cvlab.hpp" "native/cvlab/mat_handle.hpp"])
        overlay (filter fs/regular-file? (fs/glob "ext/jank-imgui" "**.{jank,cpp,hpp,h}"))
        errors (concat (violations core core-forbidden)
                       (violations overlay #"(?i)\b(?:cvlab|opencv)"))]
    (when (seq errors)
      (doseq [error errors] (println error))
      (System/exit 1))
    (println "Toolkit boundary passed")))
