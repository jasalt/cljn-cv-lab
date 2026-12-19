(ns cvlab.fixtures
  (:require [babashka.fs :as fs]
            [babashka.http-client :as http]))

(defn fetch! []
  (let [file "target/fixtures/lena.jpg"
        part (str file ".part")]
    (when-not (and (fs/exists? file) (pos? (fs/size file)))
      (fs/create-dirs "target/fixtures")
      (try
        (let [url "https://raw.githubusercontent.com/opencv/opencv/4.x/samples/data/lena.jpg"
              bytes (:body (http/get url {:as :bytes :timeout 30000}))]
          (when-not (= [-1 -40 -1] (take 3 bytes))
            (throw (ex-info "Not a JPEG" {})))
          (fs/write-bytes part bytes)
          (fs/move part file {:replace-existing true}))
        (catch Exception e
          (fs/delete-if-exists part)
          (println "Skipping optional face fixture:" (ex-message e)))))))
