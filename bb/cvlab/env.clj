(ns cvlab.env
  (:require [babashka.fs :as fs]
            [babashka.process :as p]
            [clojure.string :as str]))

(def macos?
  (str/starts-with? (System/getProperty "os.name") "Mac"))

(defn pkg [& args]
  (-> (apply p/shell {:out :string} "pkg-config" args) :out str/trim (str/split #"\s+")))

(defn- qt-libdir []
  (str/trim (:out (p/shell {:out :string} "pkg-config" "--variable=libdir" "Qt6Core"))))

(defn lib-name [base]
  ;; jank resolves -lcvlab through the JIT's linker, which on macOS only
  ;; looks for .dylib; plain .so names fail to materialize.
  (if macos? (str "lib" base ".dylib") (str "lib" base ".so")))

(defn lib-flag [base]
  ;; Absolute -l paths reach ld as direct inputs and dlopen verbatim.
  (if macos?
    (str "-l" (fs/absolutize (fs/path "target" (lib-name base))))
    (str "-l" base)))

(defn jank-flags [flags]
  ;; On macOS pkg-config also emits -F<dir> (dropped: jank's JIT parses
  ;; neither -F nor -iframework) and `-framework X`; map the latter to jank's
  ;; --framework plus -l<libdir>/X.framework/X so the dylib links and loads.
  (let [libdir (when (and macos? (some #(= % "-framework") flags)) (qt-libdir))]
    (loop [[tok & more] flags, out []]
      (cond
        (nil? tok) out
        (contains? #{"-framework" "--framework"} tok)
        (let [fw (first more)]
          (recur (rest more)
                 (cond-> (into out ["--framework" fw])
                   (seq libdir) (into [(str "-l" libdir "/" fw ".framework/" fw)]))))
        (str/starts-with? tok "-F") (recur more out)
        (re-find #"^-[IDL]" tok) (recur more (into out [(subs tok 0 2) (subs tok 2)]))
        (str/starts-with? tok "-l") (recur more (conj out tok))
        :else (recur more out)))))

(defn stale? [output inputs]
  (or (not (fs/exists? output)) (seq (fs/modified-since output inputs))))

(defn fingerprint [settings paths]
  (let [buffer (byte-array 65536)
        digest (fn [path]
                 (let [md (java.security.MessageDigest/getInstance "SHA-256")]
                   (with-open [in (clojure.java.io/input-stream (fs/file path))]
                     (loop []
                       (let [n (.read in buffer)]
                         (when (pos? n)
                           (.update md buffer 0 n)
                           (recur)))))
                   (.encodeToString (java.util.Base64/getEncoder) (.digest md))))]
    (pr-str [settings (mapv (fn [path] [path (digest path)])
                            (sort (distinct (map str paths))))])))

(defn check! []
  (when (str/blank? (System/getenv "JQT_NIX_ENV"))
    (throw (ex-info "Run inside 'nix develop' (e.g. nix develop -c bb dev qt)" {}))))

(defn- pinned-src
  "Source dir from `var`, which `nix develop` sets to the flake-pinned checkout."
  [var marker]
  (let [src (System/getenv var)]
    (when-not (and src (fs/exists? (fs/path src marker)))
      (throw (ex-info (str var " does not point at a checkout; run inside 'nix develop'")
                      {:var var :path src})))
    (str (fs/canonicalize src))))

(defn qt-src [] (pinned-src "CLJN_QT_SRC" "cljn_qt/core.jank"))

(defn imgui-src [] (pinned-src "JANK_IMGUI_SRC" "imgui/ui.jank"))

(defn datastar-src [] (pinned-src "CLJN_DATASTAR_SRC" "cljn_datastar/http.jank"))

(defn module-path [{:keys [flavour example]}]
  (let [app ["src" "test"]
        overlay ["ext/jank-imgui/src" "ext/jank-imgui/test"]]
    (case flavour
      :core app
      :qt (conj app "bench" (qt-src))
      :web (conj app (datastar-src))
      :imgui (conj (into app overlay) (imgui-src))
      :imgui-overlay (if (= example :upstream)
                       [(imgui-src) (str (fs/parent (imgui-src)) "/examples")]
                       (conj overlay "ext/jank-imgui/examples" (imgui-src))))))

(defn command [{:keys [flavour] :as target}]
  (concat [(or (System/getenv "JANK") "jank")]
          (when (= flavour :qt)
            (concat ["-D" "QT_NO_KEYWORDS"] (jank-flags (pkg "--cflags" "--libs" "Qt6Widgets"))))
          (when-not (= flavour :imgui-overlay)
            (concat (jank-flags (pkg "--cflags-only-I" "--libs-only-L" "opencv4"))
                    ["-lopencv_core" "-L" (str (fs/absolutize "target")) (lib-flag "cvlab")
                     "-I" (str (fs/absolutize "src")) "-I" (str (fs/absolutize "native"))]))
          (when (= flavour :qt) [(lib-flag "cvlab_qt") "-I" (qt-src)])
          (when (= flavour :web)
            (concat ["-I" (datastar-src)] (jank-flags (pkg "--cflags-only-I" "--libs-only-L" "libevent")) ["-levent"]))
          (when (#{:imgui :imgui-overlay} flavour)
            (let [root (fs/absolutize "target/deps/imgui")]
              (concat ["-I" (str root "/include") "-I" (str root "/include/backends")
                       "-L" (str root "/lib") "-lcvlab_imgui"]
                      (jank-flags (pkg "--cflags" "--libs" "glfw3" "gl")))))
          ["--module-path" (str/join ":" (module-path target))]))
