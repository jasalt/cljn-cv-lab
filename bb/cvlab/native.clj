(ns cvlab.native
  (:require [babashka.fs :as fs]
            [babashka.process :as p]
            [clojure.string :as str]
            [cvlab.env :as env]))

(defn- compile! [lib source deps flags]
  (let [macos? (str/starts-with? (System/getProperty "os.name") "Mac")
        install-name (when macos? [(str "-Wl,-install_name," (fs/absolutize lib))])
        args (into [(or (System/getenv "CXX") "clang++")
                    "-std=c++20" "-O2" "-fPIC" "-shared" "-Wall" "-I" "native" source "-o" lib]
                   (concat install-name
                           (env/pkg "--cflags" "--libs-only-L" "opencv4") ["-lopencv_core"] flags))
        stamp (str lib ".inputs")
        inputs (env/fingerprint args (into [source "native/cvlab/cvlab.hpp"] deps))]
    (when-not (and (fs/exists? lib) (fs/exists? stamp) (= inputs (slurp stamp)))
      (println "building" lib)
      (fs/delete-if-exists stamp)
      (apply p/shell args)
      (spit stamp inputs))))

(defn- cascades-flag
  "Bake in OpenCV's cascade directory so the binary works outside `nix develop`."
  []
  (let [dir (str (first (env/pkg "--variable=prefix" "opencv4")) "/share/opencv4/haarcascades")]
    (when (fs/directory? dir)
      [(str "-DCVLAB_DEFAULT_CASCADES=\"" dir "\"")])))

(defn build! [flavour]
  (env/check!)
  (fs/create-dirs "target")
  (compile! (str "target/" (env/lib-name "cvlab")) "native/cvlab/cvlab.cpp" []
            (concat ["-lopencv_imgproc" "-lopencv_videoio" "-lopencv_objdetect" "-lopencv_imgcodecs"]
                    (cascades-flag)))
  (when (= :qt flavour)
    (compile! (str "target/" (env/lib-name "cvlab_qt")) "native/cvlab/qt_bridge.cpp"
              [(str "target/" (env/lib-name "cvlab"))]
              (concat ["-DQT_NO_KEYWORDS" "-Ltarget" "-lcvlab"] (env/pkg "--cflags" "--libs" "Qt6Gui")))))
