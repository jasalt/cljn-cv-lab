#!/bin/sh
# usage: score.sh file.edn -> crossing events from the real tracker logic
cd /Users/user/dev/jank/cljn-cv-lab
bb -e '(let [s (slurp "src/cvlab/traffic.jank")] (load-string (clojure.string/replace (subs s (.indexOf s "(defn side") (.indexOf s "(def max-gap")) "(cpp/std.sqrt (cpp/cast cpp/double (+ (* dx dx) (* dy dy))))" "(Math/sqrt (+ (* dx dx) (* dy dy)))")))' -e '(let [cfg (:fnn (read-string (slurp "traffic.edn")))] (reduce (fn [s line] (let [o (read-string line) n (advance s o cfg)] (doseq [[c d :as k] (keys (:totals n)) :when (not= (get-in s [:totals k]) (get-in n [:totals k]))] (println (/ (:acquired-ms o) 1000.0) (if (= d :positive) "+" "-") (name c))) n)) {} (clojure.string/split-lines (slurp (first *command-line-args*)))))' "$1"
