(ns cvlab.jank
  (:require [babashka.fs :as fs]
            [babashka.process :as p]
            [clojure.edn :as edn]
            [cvlab.env :as env]
            [cvlab.native :as native]
            [cvlab.imgui-deps :as imgui]))

(def targets (edn/read-string (slurp "bb/targets.edn")))

(defn target! [id]
  (or (targets id) (throw (ex-info "Unknown build target" {:target id :choices (keys targets)}))))

(defn build! [id]
  (let [{module :ns flavour :flavour :as target} (target! id)
        ;; Never share caches: docs/upstream-issues/2026-12-19-aot-object-dso-handle-out-of-range
        cache (str "target/_cache/" id)
        tmp (fs/absolutize (str "target/tmp/" id))]
    (when-not (= flavour :imgui-overlay) (native/build! flavour))
    (when (#{:imgui :imgui-overlay} flavour) (imgui/build!))
    (when (and (fs/exists? cache)
               (or (and (#{:imgui :imgui-overlay} flavour)
                        (env/stale? cache "target/deps/imgui/stamp.edn"))
                   ;; Cached objects bind to symbols in the native libraries.
                   (env/stale? cache (concat (fs/glob "target" "libcvlab*.so")
                                             (mapcat #(fs/glob % "**.hpp")
                                                     (conj (env/module-path target) "native"))))))
      (fs/delete-tree cache))
    (fs/delete-tree tmp)
    (fs/create-dirs tmp)
    (try
      (apply p/shell {:extra-env {"TMPDIR" (str tmp)}}
             (concat (env/command target) [(str "-O" (or (System/getenv "OPT") 2))
                                    "--build-dir" cache "compile" (str module) "--name" id]))
      (println (str "built target/" id))
      (finally (fs/delete-tree tmp)))))

(defn binary! [id]
  (env/check!)
  (let [bin (str "target/" id)
        {:keys [flavour] :as target} (target! id)
        inputs (cond-> (into ["bb/targets.edn" "bb/cvlab/env.clj"] (env/module-path target))
                 (not= flavour :imgui-overlay) (conj "native" "bb/cvlab/native.clj")
                 (#{:imgui :imgui-overlay} flavour) (conj "bb/cvlab/imgui_deps.clj" "target/deps/imgui/stamp.edn"))]
    (when (#{:imgui :imgui-overlay} flavour) (imgui/build!))
    (when (or (not (fs/executable? bin))
              (env/stale? bin (filter fs/exists? inputs)))
      (build! id))
    bin))

(defn runtime-env [flavour]
  {"LD_LIBRARY_PATH" (str (fs/absolutize "target")
                          (when (#{:imgui :imgui-overlay} flavour)
                            (str ":" (fs/absolutize "target/deps/imgui/lib")
                                 (when-let [mesa (System/getenv "CVLAB_MESA_LIB")] (str ":" mesa))))
                          (when-let [path (System/getenv "LD_LIBRARY_PATH")] (str ":" path)))})

(defn run! [id & args]
  (let [bin (binary! id)]
    (when-not (= "--build-only" (first args))
      (apply p/exec {:extra-env (runtime-env (:flavour (target! id)))} bin args))))

(defn dev! [[shell & args]]
  (let [shells {"qt" {:flavour :qt :ns "cvlab.qt.dev-main"}
                "imgui" {:flavour :imgui :ns "cvlab.imgui.dev-main"}}
        {:keys [flavour ns]} (or (shells shell) (throw (ex-info "Usage: bb dev qt|imgui [args]" {})))]
    (native/build! flavour)
    (when (= :imgui flavour) (imgui/build!))
    ;; The JIT process holds jank's LLVM; Mesa's llvmpipe would load a second,
    ;; different one and crash. softpipe needs no LLVM. AOT binaries are fine.
    (apply p/exec {:extra-env (cond-> (runtime-env flavour)
                                (= :imgui flavour) (assoc "GALLIUM_DRIVER" "softpipe"))}
           (concat (env/command {:flavour flavour}) ["run-main" ns] args))))
