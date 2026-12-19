(ns cvlab.native
  (:require [babashka.fs :as fs]
            [babashka.process :as p]
            [cvlab.env :as env]))

(defn- compile! [lib source deps flags]
  (when (env/stale? lib (into [source "bb/cvlab/native.clj" "native/cvlab/cvlab.hpp"] deps))
    (println "building" lib)
    (apply p/shell (or (System/getenv "CXX") "clang++")
           "-std=c++20" "-O2" "-fPIC" "-shared" "-Wall" "-I" "native" source "-o" lib
           (concat (env/pkg "--cflags" "--libs-only-L" "opencv4") ["-lopencv_core"] flags))))

(defn build! [flavour]
  (env/check!)
  (fs/create-dirs "target")
  (compile! "target/libcvlab.so" "native/cvlab/cvlab.cpp" []
            ["-lopencv_imgproc" "-lopencv_videoio" "-lopencv_objdetect" "-lopencv_imgcodecs"])
  (when (= :qt flavour)
    (compile! "target/libcvlab_qt.so" "native/cvlab/qt_bridge.cpp"
              ["native/cvlab/qt_bridge.hpp" "target/libcvlab.so"]
              (concat ["-DQT_NO_KEYWORDS" "-Ltarget" "-lcvlab"] (env/pkg "--cflags" "--libs" "Qt6Gui")))))
