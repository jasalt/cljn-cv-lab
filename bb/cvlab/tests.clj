(ns cvlab.tests
  (:require [babashka.process :as p]
            [clojure.string :as str]
            [cvlab.fixtures :as fixtures]
            [cvlab.jank :as jank]))

(defn select-tests [args]
  (let [tests (filter (comp :success val) jank/targets)
        names (fn [[id target]] [id (name (:flavour target))])
        known (set (mapcat names tests))]
    (when-let [bad (first (remove known args))]
      (throw (ex-info "Unknown test or flavour" {:argument bad :choices known})))
    (filter #(or (empty? args) (some (set args) (names %))) tests)))

(defn check! [id pattern]
  (let [bin (jank/binary! id)
        env (assoc (jank/runtime-env (:flavour (jank/target! id)))
                    ;; Empty: tests use the cascade directory built into libcvlab,
                    ;; as a user outside `nix develop` does.
                    "CVLAB_CASCADES" ""
                    "QT_QPA_PLATFORM" (or (System/getenv "QT_QPA_PLATFORM") "offscreen"))
        {:keys [exit out]} (p/shell {:extra-env env :continue true :out :string :err :out}
                                    "timeout" (or (System/getenv "CVLAB_TEST_TIMEOUT") "300") bin)]
    (print out)
    (flush)
    ;; ClojureNative can exit 0 after an uncaught exception.
    (when-let [reason (cond
                        (= 124 exit) "timed out"
                        (not (zero? exit)) "exited non-zero"
                        (not (some #(re-matches (re-pattern pattern) %) (str/split-lines out)))
                        "did not report success")]
      (throw (ex-info (str id " " reason) {:exit exit})))))

(defn suite! [args]
  (let [tests (select-tests args)]
    (fixtures/fetch!)
    (doseq [[id {:keys [success]}] tests]
      (check! id success))))
