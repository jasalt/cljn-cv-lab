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

(defn prepare! [flavour]
  (env/check!)
  (when (and env/macos? (#{:imgui :imgui-overlay} flavour))
    (throw (ex-info "The ImGui targets need Linux; on macOS use the Qt ones" {:flavour flavour})))
  (when-not (= flavour :imgui-overlay) (native/build! flavour))
  (when (#{:imgui :imgui-overlay} flavour) (imgui/build!)))

(defn- build-inputs [id]
  (let [{module :ns flavour :flavour :as target} (target! id)
        modules (env/module-path target)
        args (into (vec (env/command target))
                   [(str "-O" (or (System/getenv "OPT") 2)) "--build-dir"
                    (str "target/_cache/" id) "compile" (str module) "--name" id])
        native-files (concat (mapcat #(fs/glob % "**.hpp") modules)
                             (when-not (= :imgui-overlay flavour)
                               (concat (fs/glob "native" "**.hpp") [(str "target/" (env/lib-name "cvlab"))]))
                             (when (= :qt flavour) [(str "target/" (env/lib-name "cvlab_qt"))])
                             (when (#{:imgui :imgui-overlay} flavour) ["target/deps/imgui/stamp.edn"]))]
    {:args args
     :key (env/fingerprint args (concat native-files
                                        (mapcat #(fs/glob % "**.jank") modules)))}))

(defn- compile! [id {:keys [args key]}]
  (let [cache (str "target/_cache/" id)
        cache-stamp (str cache ".inputs")
        bin-stamp (str "target/" id ".inputs")
        tmp (fs/absolutize (str "target/tmp/" id))]
    (when-not (and (fs/exists? cache-stamp) (= key (slurp cache-stamp)))
      (fs/delete-tree cache))
    (fs/delete-if-exists cache-stamp)
    (fs/delete-if-exists bin-stamp)
    (fs/delete-tree tmp)
    (fs/create-dirs tmp)
    (try
      (apply p/shell {:extra-env {"TMPDIR" (str tmp)}} args)
      (spit cache-stamp key)
      (spit bin-stamp key)
      (println (str "built target/" id))
      (finally (fs/delete-tree tmp)))))

(defn build! [id]
  (prepare! (:flavour (target! id)))
  (compile! id (build-inputs id)))

(defn prepared-binary! [id]
  (let [bin (str "target/" id)
        stamp (str bin ".inputs")
        {:keys [key] :as inputs} (build-inputs id)]
    (when-not (and (fs/executable? bin) (fs/exists? stamp)
                   (= key (slurp stamp)))
      (compile! id inputs))
    bin))

(defn binary! [id]
  (prepare! (:flavour (target! id)))
  (prepared-binary! id))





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
