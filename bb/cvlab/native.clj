(ns cvlab.native
  (:require [babashka.fs :as fs]
            [babashka.process :as p]
            [cvlab.env :as env]))

(defn- compile! [lib source deps flags]
  (let [args (into [(or (System/getenv "CXX") "clang++")
                    "-std=c++20" "-O2" "-fPIC" "-shared" "-Wall" "-I" "native" source "-o" lib]
                   (concat (env/pkg "--cflags" "--libs-only-L" "opencv4") ["-lopencv_core"] flags))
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
  (compile! "target/libcvlab.so" "native/cvlab/cvlab.cpp" []
            (concat ["-lopencv_imgproc" "-lopencv_videoio" "-lopencv_objdetect" "-lopencv_imgcodecs"]
                    (cascades-flag)))
  (when (= :qt flavour)
    (compile! "target/libcvlab_qt.so" "native/cvlab/qt_bridge.cpp"
              ["native/cvlab/qt_bridge.hpp" "target/libcvlab.so"]
              (concat ["-DQT_NO_KEYWORDS" "-Ltarget" "-lcvlab"] (env/pkg "--cflags" "--libs" "Qt6Gui")))))
