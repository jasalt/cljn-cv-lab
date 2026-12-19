(ns cvlab.env
  (:require [babashka.fs :as fs]
            [babashka.process :as p]
            [clojure.string :as str]))

(defn pkg [& args]
  (-> (apply p/shell {:out :string} "pkg-config" args) :out str/trim (str/split #"\s+")))

(defn jank-flags [flags]
  (mapcat (fn [flag]
            (cond
              (re-find #"^-[IDL]" flag) [(subs flag 0 2) (subs flag 2)]
              (str/starts-with? flag "-l") [flag]))
          flags))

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

(defn qt-src []
  (let [src (or (System/getenv "CLJN_QT_SRC") "../cljn-qt/src")]
    (when-not (fs/exists? (fs/path src "cljn_qt/core.jank"))
      (throw (ex-info "cljn-qt not found; set CLJN_QT_SRC" {:path src})))
    (str (fs/canonicalize src))))

(defn imgui-src []
  (let [src (or (System/getenv "JANK_IMGUI_SRC") "../jank-imgui/src")]
    (when-not (fs/exists? (fs/path src "imgui/ui.jank"))
      (throw (ex-info "jank-imgui not found; set JANK_IMGUI_SRC" {:path src})))
    (str (fs/canonicalize src))))

(defn module-path [{:keys [flavour example]}]
  (let [app ["src" "test"]
        overlay ["ext/jank-imgui/src" "ext/jank-imgui/test"]]
    (case flavour
      :core app
      :qt (conj app "bench" (qt-src))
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
                    ["-lopencv_core" "-L" (str (fs/absolutize "target")) "-lcvlab"
                     "-I" (str (fs/absolutize "src")) "-I" (str (fs/absolutize "native"))]))
          (when (= flavour :qt) ["-lcvlab_qt" "-I" (qt-src)])
          (when (#{:imgui :imgui-overlay} flavour)
            (let [root (fs/absolutize "target/deps/imgui")]
              (concat ["-I" (str root "/include") "-I" (str root "/include/backends")
                       "-L" (str root "/lib") "-lcvlab_imgui"]
                      (jank-flags (pkg "--cflags" "--libs" "glfw3" "gl")))))
          ["--module-path" (str/join ":" (module-path target))]))
