(ns cvlab.fixtures
  (:require [babashka.fs :as fs]
            [babashka.http-client :as http]))

(def photos
  "Optional test photos: lena (a face), dog (a bicycle and a truck, for the
   road-user detector)."
  [{:file "target/fixtures/lena.jpg"
    :url "https://raw.githubusercontent.com/opencv/opencv/4.x/samples/data/lena.jpg"}
   {:file "target/fixtures/dog.jpg"
    :url "https://raw.githubusercontent.com/AlexeyAB/darknet/59596d7880f6504768df41d6daa586f5cb2b932f/data/dog.jpg"}])

(defn fetch! []
  (doseq [{:keys [file url]} photos
          :let [part (str file ".part")]]
    (when-not (and (fs/exists? file) (pos? (fs/size file)))
      (fs/create-dirs "target/fixtures")
      (try
        (let [bytes (:body (http/get url {:as :bytes :timeout 30000}))]
          (when-not (= [-1 -40 -1] (take 3 bytes))
            (throw (ex-info "Not a JPEG" {})))
          (fs/write-bytes part bytes)
          (fs/move part file {:replace-existing true}))
        (catch Exception e
          (fs/delete-if-exists part)
          (println "Skipping optional fixture" file ":" (ex-message e)))))))
