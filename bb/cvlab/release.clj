(ns cvlab.release
  "macOS standalone .app bundle: the AOT binary plus its native libraries,
   Qt plugins and data, with install names rewritten to @rpath. Sign nested code
   before sealing the application."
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

(defn- otool-deps [path]
  (let [out (:out (run ["otool" "-L" path]))]
    (->> (rest (str/split-lines out))
         (map str/trim)
         (remove str/blank?)
         (map #(first (str/split % #" \(compatibility version")))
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
      (let [rel (str (fs/path "Frameworks" name))]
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
    {:entries @entries :source->dest @source->dest :deps-by-dest @deps-by-dest}))

(defn- copy-entry! [app {:keys [src dest]}]
  (let [out (fs/path app dest)]
    (fs/create-dirs (fs/parent out))
    (run ["cp" "-fL" src (str out)])))

(defn- patch-entry! [app-dir {:keys [src dest type]} deps source->dest]
  (let [out (str (fs/path app-dir dest))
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
                  :exe "@executable_path/../Frameworks"
                  :lib "@loader_path"
                  :plugin "@loader_path/../../Frameworks")]
      (run ["install_name_tool" "-add_rpath" rpath out]))
    (doseq [dep (remove system-dep? (otool-deps out))]
      (when-not (and (re-matches #"@rpath/[^/]+" dep)
                     (fs/regular-file? (fs/path app-dir "Frameworks" (fs/file-name dep))))
        (throw (ex-info "Unresolved bundle dependency" {:file out :dependency dep}))))))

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

(defn- app-name [] "cljn-cv-lab")

(def bundle-id "dev.jank.cljn-cv-lab")

(defn- release-dir []
  (let [arch (str/trim (:out (run ["uname" "-m"])))]
    (fs/absolutize (fs/path "release" (str (app-name) "-macos-" arch)))))

(defn- info-plist []
  (str "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
       "<!DOCTYPE plist PUBLIC \"-//Apple//DTD PLIST 1.0//EN\" "
       "\"http://www.apple.com/DTDs/PropertyList-1.0.dtd\">\n"
       "<plist version=\"1.0\"><dict>\n"
       "  <key>CFBundleName</key><string>cljn-cv-lab</string>\n"
       "  <key>CFBundleDisplayName</key><string>cljn-cv-lab</string>\n"
       "  <key>CFBundleIdentifier</key><string>" bundle-id "</string>\n"
       "  <key>CFBundleExecutable</key><string>cljn-cv-lab</string>\n"
       "  <key>CFBundlePackageType</key><string>APPL</string>\n"
       "  <key>CFBundleShortVersionString</key><string>0.1</string>\n"
       "  <key>CFBundleVersion</key><string>0.1</string>\n"
       "  <key>CFBundleDevelopmentRegion</key><string>en</string>\n"
       "  <key>CFBundleSupportedPlatforms</key><array><string>MacOSX</string></array>\n"
       "  <key>NSHighResolutionCapable</key><true/>\n"
       "  <key>NSCameraUsageDescription</key><string>cljn-cv-lab can analyze a camera frame.</string>\n"
       "  <key>LSApplicationCategoryType</key><string>public.app-category.utilities</string>\n"
       "</dict></plist>\n"))

(defn release!
  "Build the Qt AOT binary and assemble release/cljn-cv-lab-macos-<arch>/
   cljn-cv-lab.app plus a sibling .zip. macOS only. Ad-hoc signed for local
   use; optionally set CVLAB_RELEASE_SIGN_IDENTITY to a Developer ID identity
   for distribution (see docs/release.md)."
  []
  (when-not (macos?)
    (throw (ex-info "bb release is currently macOS-only" {:os (System/getProperty "os.name")})))
  (env/check!)
  (models/fetch!)
  (jank/prepare! :qt)
  (jank/prepared-binary! "qt.main")

  (let [dir (str (release-dir))
        app (str (fs/path dir "cljn-cv-lab.app"))
        contents (str (fs/path app "Contents"))
        resources (fs/path contents "Resources")
        qt-plugins (qt-plugins-dir)
        opencv-prefix (str/trim (:out (run ["pkg-config" "--variable=prefix" "opencv4"])))
        roots (concat
               [{:src (str (fs/absolutize "target/qt.main"))
                 :dest "MacOS/cljn-cv-lab"
                 :type :exe}]
               (for [rel ["platforms/libqcocoa.dylib"
                          "styles/libqmacstyle.dylib"]
                     :let [src (fs/path qt-plugins rel)]]
                 {:src (str src) :dest (str (fs/path "PlugIns" rel)) :type :plugin}))
        {:keys [entries source->dest deps-by-dest]} (trace-mach-o roots)]
    (fs/delete-tree dir)
    (fs/create-dirs contents)
    (doseq [entry entries]
      (copy-entry! contents entry))
    (doseq [entry entries]
      (patch-entry! contents entry (get deps-by-dest (:dest entry)) source->dest))
    (doseq [{:keys [name]} models/files]
      (copy-resource! (fs/path (models/dir) name) (fs/path resources "models" name)))
    ;; The app's face step uses this cascade by default; other stock cascades
    ;; can still be passed explicitly through CVLAB_CASCADES.
    (copy-resource! (fs/path opencv-prefix "share" "opencv4" "haarcascades"
                             "haarcascade_frontalface_default.xml")
                    (fs/path resources "share" "haarcascades"
                             "haarcascade_frontalface_default.xml"))
    (spit (str (fs/path resources "qt.conf")) "[Paths]\nPlugins = PlugIns\n")
    (spit (str (fs/path contents "Info.plist")) (info-plist))
    (run ["plutil" "-lint" (str (fs/path contents "Info.plist"))])
    (let [identity (or (not-empty (System/getenv "CVLAB_RELEASE_SIGN_IDENTITY")) "-")
          developer? (not= identity "-")
          sign (concat ["codesign" "--force" "--sign" identity]
                       (when developer? ["--timestamp" "--options" "runtime"]))]
      (doseq [{:keys [dest type]} entries :when (not= type :exe)]
        (apply p/shell {:err :string} (concat sign [(str (fs/path contents dest))])))
      (when-not (fs/executable? (fs/path contents "MacOS" (app-name)))
        (throw (ex-info "Missing app executable" {:app app})))
      (run (concat sign (when developer? ["--entitlements" "native/cvlab/camera.plist"]) [app]))
      (run ["codesign" "--verify" "--deep" "--strict" app]))
    (let [zip (str dir ".zip")]
      (fs/delete-if-exists zip)
      (run ["ditto" "-c" "-k" "--keepParent" (str app) zip])
      (println "release app:" (str app))
      (println "release zip:" zip)
      {:dir (str dir) :app (str app) :zip zip})))
