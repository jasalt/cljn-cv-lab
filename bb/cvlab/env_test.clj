(ns cvlab.env-test
  (:require [babashka.fs :as fs]
            [clojure.test :refer [deftest is]]
            [cvlab.env :as env]
            [cvlab.tests :as tests]))

(deftest flag-splitting
  (is (= ["-I" "/a" "-D" "QT" "-L" "/b" "-lQt"]
         (env/jank-flags ["-I/a" "-DQT" "-L/b" "-lQt" "-pthread"]))))

(deftest filtering
  (is (= ["qt.window-test"] (map key (tests/select-tests ["qt.window-test"]))))
  (is (every? #(= :qt (:flavour (val %))) (tests/select-tests ["qt"])))
  (is (thrown? Exception (tests/select-tests ["missing"]))))

(deftest staleness
  (fs/with-temp-dir [dir {}]
    (let [out (fs/path dir "bin") src (fs/path dir "src")]
      (fs/create-file src)
      (is (env/stale? out [src]))
      (fs/create-file out)
      (is (not (env/stale? out [src])))
      (fs/set-last-modified-time out (fs/millis->file-time 1000))
      (is (env/stale? out [src])))))

(deftest content-fingerprint
  (fs/with-temp-dir [dir {}]
    (let [path (str (fs/path dir "lib.so"))
          timestamp (fs/millis->file-time 1000)]
      (spit path "old")
      (let [before (env/fingerprint ["-O2"] [path])]
        (fs/set-last-modified-time path timestamp)
        (is (= before (env/fingerprint ["-O2"] [path])))
        (is (not= before (env/fingerprint ["-O0"] [path])))
        (spit path "new")
        (fs/set-last-modified-time path timestamp)
        (is (not= before (env/fingerprint ["-O2"] [path])))))))
