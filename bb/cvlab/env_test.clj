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
