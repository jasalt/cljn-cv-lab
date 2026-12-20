(ns cvlab.release
  "macOS standalone release folder: target/qt.main plus its native libraries,
   Qt platform/style plugins, model, and face cascade, with install names
   rewritten to @rpath and ad-hoc signed. The result can be zipped and uploaded
   to a GitHub release."
  (:require [babashka.fs :as fs]
            [babashka.process :as p]
            [clojure.string :as str]
            [cvlab.env :as env]
            [cvlab.jank :as jank]
            [cvlab.models :as models]))

(defn- macos? []
  (str/starts-with? (System/getProperty "os.name") "Mac"))

(defn- run [args]
  (apply p/shell {:out :string} args))

(defn- run-in [dir args]
  (apply p/shell {:out :string :dir (str dir)} args))

(defn- otool-deps [path]
  (let [out (:out (run ["otool" "-L" path]))]
    (->> (rest (str/split-lines out))
         (map str/trim)
         (remove str/blank?)
         (map #(first (str/split % #"\s+")))
         vec)))

(defn- otool-rpaths [path]
  (let [out (:out (run ["otool" "-l" path]))]
    (->> (re-seq #"(?ms)^\s+cmd LC_RPATH\s*$.*?^\s+path (.+?) \(offset \d+\)\s*$" out)
         (map second)
         distinct
         vec)))

(defn- system-dep? [path]
  (or (str/starts-with? path "/usr/lib/")
      (str/starts-with? path "/usr/libexec/")
      (str/starts-with? path "/System/Library/")
      (str/starts-with? path "/System/Volumes/")
      (str/starts-with? path "/System/iOSSupport/")))

(defn- lib-file-name [path]
  (let [base (str (fs/file-name path))]
    (if (str/includes? base ".dylib") base (str base ".dylib"))))

(defn- unique-lib-dest [dest->source src]
  (let [base (lib-file-name src)]
    (loop [name base n 1]
      (let [rel (str (fs/path "lib" name))]
        (cond
          (not (contains? dest->source rel)) rel
          (= (get dest->source rel) src) rel
          :else (recur (str n "-" base) (inc n)))))))

(defn- trace-mach-o
  "Breadth-first closure of non-system dylibs starting from roots.
   Roots/entries are {:src absolute-source :dest relative-dest :type #{:exe :lib :plugin}}."
  [roots]
  (let [source->dest (volatile! {})
        dest->source (volatile! {})
        entries (volatile! [])
        deps-by-dest (volatile! {})]
    (doseq [{:keys [src dest] :as root} roots]
      (vswap! source->dest assoc src dest)
      (vswap! dest->source assoc dest src)
      (vswap! entries conj root))
    (loop [queue (vec roots)]
      (if-let [entry (first queue)]
        (let [rest-queue (subvec queue 1)
              src (:src entry)
              deps (otool-deps src)]
          (vswap! deps-by-dest assoc (:dest entry) deps)
          (let [queue
                (reduce
                 (fn [q dep]
                   (cond
                     (system-dep? dep) q
                     (not (fs/exists? dep))
                     (throw (ex-info "Missing dylib dependency" {:file src :dependency dep}))
                     (contains? @source->dest dep) q
                     :else
                     (let [dest (unique-lib-dest @dest->source dep)
                           new-entry {:src dep :dest dest :type :lib}]
                       (vswap! source->dest assoc dep dest)
                       (vswap! dest->source assoc dest dep)
                       (vswap! entries conj new-entry)
                       (conj q new-entry))))
                 rest-queue
                 deps)]
            (recur queue)))
        nil))
    {:entries @entries
     :source->dest @source->dest
     :deps-by-dest @deps-by-dest}))

(defn- copy-entry! [release-dir {:keys [src dest]}]
  (let [out (fs/path release-dir dest)]
    (fs/create-dirs (fs/parent out))
    (run ["cp" "-fL" src (str out)])))

(defn- patch-entry! [release-dir {:keys [src dest type]} deps source->dest]
  (let [out (str (fs/path release-dir dest))
        changes (mapcat (fn [dep]
                          (when-not (system-dep? dep)
                            (let [new-name (str (fs/file-name (get source->dest dep)))]
                              ["-change" dep (str "@rpath/" new-name)])))
                        deps)
        args (concat ["install_name_tool"]
                     (when-not (= type :exe)
                       ["-id" (str "@rpath/" (fs/file-name dest))])
                     changes
                     (mapcat #(vector "-delete_rpath" %) (otool-rpaths src))
                     [out])]
    (run args)
    (let [rpath (case type
                  :exe "@executable_path/lib"
                  :lib "@loader_path"
                  :plugin "@loader_path/../../lib")]
      (run ["install_name_tool" "-add_rpath" rpath out]))
    ;; arm64 macOS requires every modified Mach-O to carry a valid signature.
    (p/shell {:out :string :err :string} "codesign" "--force" "--sign" "-" out)))

(defn- qt-plugins-dir []
  (or (some (fn [dir] (when (fs/directory? dir) dir))
            (remove str/blank? (str/split (or (System/getenv "QT_PLUGIN_PATH") "") #":")))
      (let [prefix (str/trim (:out (run ["pkg-config" "--variable=prefix" "Qt6Core"])))]
        (str (fs/path prefix "lib" "qt-6" "plugins")))))

(defn- copy-resource! [src dest]
  (when-not (fs/exists? src)
    (throw (ex-info "Missing release resource" {:source (str src) :dest (str dest)})))
  (fs/create-dirs (fs/parent dest))
  (run ["cp" "-fL" (str src) (str dest)]))

(defn- release-dir []
  (let [arch (str/trim (:out (run ["uname" "-m"])))]
    (fs/absolutize (fs/path "release" (str "cljn-cv-lab-macos-" arch)))))

(defn release!
  "Build the Qt AOT binary and assemble release/cljn-cv-lab-macos-<arch>/
   plus a sibling .zip. macOS only."
  []
  (when-not (macos?)
    (throw (ex-info "bb release is currently macOS-only" {:os (System/getProperty "os.name")})))
  (env/check!)
  (models/fetch!)
  (jank/prepare! :qt)
  (jank/prepared-binary! "qt.main")

  (let [dir (release-dir)
        qt-plugins (qt-plugins-dir)
        opencv-prefix (str/trim (:out (run ["pkg-config" "--variable=prefix" "opencv4"])))
        roots (concat
               [{:src (str (fs/absolutize "target/qt.main"))
                 :dest "cljn-cv-lab"
                 :type :exe}
                {:src (str (fs/absolutize (fs/path "target" (env/lib-name "cvlab"))))
                 :dest (str (fs/path "lib" (env/lib-name "cvlab")))
                 :type :lib}
                {:src (str (fs/absolutize (fs/path "target" (env/lib-name "cvlab_qt"))))
                 :dest (str (fs/path "lib" (env/lib-name "cvlab_qt")))
                 :type :lib}]
               (for [rel ["platforms/libqcocoa.dylib"
                          "styles/libqmacstyle.dylib"]
                     :let [src (fs/path qt-plugins rel)]
                     :when (fs/exists? src)]
                 {:src (str src) :dest (str (fs/path "plugins" rel)) :type :plugin}))
        {:keys [entries source->dest deps-by-dest]} (trace-mach-o roots)]
    (fs/delete-tree dir)
    (fs/create-dirs dir)
    (doseq [entry entries]
      (copy-entry! dir entry))
    (doseq [entry entries]
      (patch-entry! dir entry (get deps-by-dest (:dest entry)) source->dest))
    (doseq [{:keys [name]} models/files]
      (copy-resource! (fs/path (models/dir) name) (fs/path dir "models" name)))
    ;; The app's face step uses this cascade by default; other stock cascades
    ;; can still be passed explicitly through CVLAB_CASCADES.
    (copy-resource! (fs/path opencv-prefix "share" "opencv4" "haarcascades"
                             "haarcascade_frontalface_default.xml")
                    (fs/path dir "share" "haarcascades"
                             "haarcascade_frontalface_default.xml"))
    (spit (str (fs/path dir "qt.conf"))
          "[Paths]\nPrefix = .\nPlugins = plugins\n")
    (let [parent (fs/parent dir)
          zip (str (fs/path parent (str (fs/file-name dir) ".zip")))]
      (fs/delete-if-exists zip)
      (run-in parent ["ditto" "-c" "-k" "--keepParent" (str (fs/file-name dir)) zip])
      (println "release folder:" (str dir))
      (println "release zip:" zip)
      {:dir (str dir) :zip zip})))
