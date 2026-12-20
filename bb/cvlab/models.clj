(ns cvlab.models
  "COCO YOLOv4-tiny for the :objects pipeline step, fetched into target/models
   (override with CVLAB_MODELS). Pinned by SHA-256: the weights are a GitHub
   release asset, the cfg a file at a fixed darknet commit."
  (:require [babashka.fs :as fs]
            [babashka.http-client :as http]))

(def files
  [{:name "yolov4-tiny.cfg"
    :url "https://raw.githubusercontent.com/AlexeyAB/darknet/59596d7880f6504768df41d6daa586f5cb2b932f/cfg/yolov4-tiny.cfg"
    :sha256 "f858e3724962eedf3ac44e3b6cb3f0c3d9ed067c306bb831f539c578b924c90e"}
   {:name "yolov4-tiny.weights"
    :url "https://github.com/AlexeyAB/darknet/releases/download/darknet_yolo_v4_pre/yolov4-tiny.weights"
    :sha256 "cf9fbfd0f6d4869b35762f56100f50ed05268084078805f0e7989efe5bb8ca87"}])

(defn dir [] (or (not-empty (System/getenv "CVLAB_MODELS")) "target/models"))

(defn- sha256 [path]
  (let [md (java.security.MessageDigest/getInstance "SHA-256")]
    (.update md (fs/read-all-bytes path))
    (apply str (map #(format "%02x" %) (.digest md)))))

(defn fetch!
  "Download missing or corrupt model files. Returns true when all are present.
   With :optional? true (bb test), a failed download prints and returns false."
  ([] (fetch! {}))
  ([{:keys [optional?]}]
   (fs/create-dirs (dir))
   (every? true?
           (for [{:keys [name url sha256] :as f} files
                 :let [file (str (fs/path (dir) name))
                       part (str file ".part")]]
             (if (and (fs/exists? file) (= sha256 (cvlab.models/sha256 file)))
               true
               (try
                 (println "fetching" file)
                 (fs/write-bytes part (:body (http/get url {:as :bytes :timeout 120000})))
                 (let [got (cvlab.models/sha256 part)]
                   (when-not (= sha256 got)
                     (throw (ex-info (str name ": SHA-256 " got ", expected " sha256) {:file f}))))
                 (fs/move part file {:replace-existing true})
                 true
                 (catch Exception e
                   (fs/delete-if-exists part)
                   (if optional?
                     (do (println "Skipping optional model:" (ex-message e)) false)
                     (throw e)))))))))
