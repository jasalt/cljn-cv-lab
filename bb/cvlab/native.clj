(ns cvlab.native
  (:require [babashka.fs :as fs]
            [babashka.process :as p]
            [cvlab.env :as env]))

(defn build! []
  (env/check!)
  (let [lib "target/libcvlab.so"]
    (when (env/stale? lib ["native" "bb/cvlab/native.clj"])
      (fs/create-dirs "target")
      (println "building" lib)
      (apply p/shell (or (System/getenv "CXX") "clang++")
             "-std=c++20" "-O2" "-fPIC" "-shared" "-Wall" "-D" "QT_NO_KEYWORDS" "-I" "native"
             (concat (map str (fs/glob "native/cvlab" "*.cpp"))
                     (env/pkg "--cflags" "Qt6Gui" "opencv4")
                     (env/pkg "--libs-only-L" "opencv4")
                     ["-lopencv_core" "-lopencv_imgproc" "-lopencv_videoio" "-lopencv_objdetect"]
                     (env/pkg "--libs" "Qt6Gui") ["-o" lib])))))
