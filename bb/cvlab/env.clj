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

(defn check! []
  (when (str/blank? (System/getenv "JQT_NIX_ENV"))
    (throw (ex-info "Run inside 'devenv shell' (e.g. devenv shell -- bb dev)" {}))))

(defn qt-src []
  (let [src (or (System/getenv "CLJN_QT_SRC") "../cljn-qt/src")]
    (when-not (fs/exists? (fs/path src "cljn_qt/core.jank"))
      (throw (ex-info "cljn-qt not found; set CLJN_QT_SRC" {:path src})))
    (str (fs/canonicalize src))))

(defn command [flavour]
  (let [qt (when (= :qt flavour) (qt-src))]
    (concat [(or (System/getenv "JANK") "jank")]
            (when qt (concat ["-D" "QT_NO_KEYWORDS"] (jank-flags (pkg "--cflags" "--libs" "Qt6Widgets"))))
            (jank-flags (pkg "--cflags-only-I" "--libs-only-L" "opencv4"))
            ["-lopencv_core" "-L" (str (fs/absolutize "target")) "-lcvlab"
             "-I" (str (fs/absolutize "src")) "-I" (str (fs/absolutize "native"))]
            (when qt ["-lcvlab_qt" "-I" qt])
            ["--module-path" (if qt (str "src:test:bench:" qt) "src:test")])))
