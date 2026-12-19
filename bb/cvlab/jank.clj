(ns cvlab.jank
  (:require [babashka.fs :as fs]
            [babashka.process :as p]
            [clojure.edn :as edn]
            [cvlab.env :as env]
            [cvlab.native :as native]))

(def targets (edn/read-string (slurp "bb/targets.edn")))

(defn target! [id]
  (or (targets id) (throw (ex-info "Unknown build target" {:target id :choices (keys targets)}))))

(defn build! [id]
  (let [{module :ns flavour :flavour} (target! id)
        ;; Never share caches: docs/upstream-issues/2026-12-19-aot-object-dso-handle-out-of-range
        cache (str "target/_cache/" id)
        tmp (fs/absolutize (str "target/tmp/" id))]
    (native/build! flavour)
    (when (and (fs/exists? cache)
               (env/stale? cache (mapcat #(fs/glob % "**.hpp") (cond-> ["src" "native"] (= flavour :qt) (conj (env/qt-src))))))
      (fs/delete-tree cache))
    (fs/delete-tree tmp)
    (fs/create-dirs tmp)
    (try
      (apply p/shell {:extra-env {"TMPDIR" (str tmp)}}
             (concat (env/command flavour) [(str "-O" (or (System/getenv "OPT") 2))
                                    "--build-dir" cache "compile" (str module) "--name" id]))
      (println (str "built target/" id))
      (finally (fs/delete-tree tmp)))))

(defn binary! [id]
  (env/check!)
  (let [bin (str "target/" id)
        qt? (= :qt (:flavour (target! id)))
        inputs (cond-> ["src" "native" "test" "bb/targets.edn" "bb/cvlab/env.clj" "bb/cvlab/native.clj"]
                 qt? (conj "bench" (env/qt-src)))]
    (when (or (not (fs/executable? bin))
              (env/stale? bin inputs))
      (build! id))
    bin))

(def runtime-env
  {"LD_LIBRARY_PATH" (str (fs/absolutize "target")
                          (when-let [path (System/getenv "LD_LIBRARY_PATH")] (str ":" path)))})

(defn run! [id & args]
  (let [bin (binary! id)]
    (when-not (= "--build-only" (first args))
      (apply p/exec {:extra-env runtime-env} bin args))))

(defn dev! [[shell & args]]
  (when-not (= shell "qt") (throw (ex-info "Usage: bb dev qt [args]" {})))
  (native/build! :qt)
  (apply p/exec {:extra-env runtime-env} (concat (env/command :qt) ["run-main" "cvlab.qt.dev-main"] args)))
