(ns cvlab.recorded-test
  (:require [clojure.test :refer [deftest is]]
            [cvlab.recorded :as recorded]))

(defn- ms [s] (.toEpochMilli (java.time.Instant/parse s)))

(deftest daytime-is-tokyo-time
  (is (recorded/daytime? (ms "2026-12-21T07:10:23Z")))        ; 16:10
  (is (not (recorded/daytime? (ms "2026-12-21T07:37:45Z"))))  ; 16:37, dusk
  (is (not (recorded/daytime? (ms "2026-12-20T18:20:23Z"))))) ; 03:20

(deftest picks-longest-daytime
  (let [day (ms "2026-12-21T03:00:00Z") night (ms "2026-12-20T18:00:00Z")]
    (is (= "b" (:dir (recorded/pick [{:dir "a" :wall-start-ms day :duration-s 10}
                                     {:dir "b" :wall-start-ms day :duration-s 20}
                                     {:dir "c" :wall-start-ms night :duration-s 99}]))))
    (is (nil? (recorded/pick [{:dir "c" :wall-start-ms night :duration-s 99}])))))

(deftest config-keeps-geometry
  (let [base {:offset-ms 20000
              :fnn {:source {:kind :youtube :live? true} :detector {:conf 25} :gate [[0 0] [1 1]]}
              :ann {:source {:kind :youtube :live? true} :detector {:conf 25}}}
        rec {:dir "rec" :duration-s 123.5}
        c (recorded/config base rec true)]
    (is (= {:kind :file :path "rec/fnn.ts" :paced? true :loop-ms 123500} (get-in c [:fnn :source])))
    (is (= "rec/ann.ts" (get-in c [:ann :recording])))
    (is (= [[0 0] [1 1]] (get-in c [:fnn :gate])))
    (is (= {:conf 25 :model "yolo11s-960-fp16.mlpackage@gpu"} (get-in c [:ann :detector])))
    (is (= {:conf 25} (get-in (recorded/config base rec false) [:ann :detector])))
    (is (= recorded/analysis (:analysis c)))))
