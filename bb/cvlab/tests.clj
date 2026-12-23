(ns cvlab.tests
  (:require [babashka.process :as p]
            [clojure.string :as str]
            [cvlab.env :as env]
            [cvlab.fixtures :as fixtures]
            [cvlab.models :as models]
            [cvlab.jank :as jank]))

(def ^:private imgui? (comp #{:imgui :imgui-overlay} :flavour val))

(defn select-tests
  "Tests matching args (flavours or names); all of them without args, except
   the Linux-only ImGui ones on macOS."
  [args & [{:keys [macos?] :or {macos? env/macos?}}]]
  (let [tests (filter (comp :success val) jank/targets)
        names (fn [[id target]] [id (name (:flavour target))])
        known (set (mapcat names tests))]
    (when-let [bad (first (remove known args))]
      (throw (ex-info "Unknown test or flavour" {:argument bad :choices known})))
    (if (seq args)
      (filter #(some (set args) (names %)) tests)
      (remove #(and macos? (imgui? %)) tests))))

(defn check! [id pattern bin]
  (let [env (assoc (jank/runtime-env (:flavour (jank/target! id)))
                   ;; Exercise the cascade path built into libcvlab.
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

(defn job-limit [value]
  (let [n (if value (parse-long value) 1)]
    (when-not (and n (pos? n) (<= n Integer/MAX_VALUE))
      (throw (ex-info "CVLAB_JOBS must be a positive integer" {:value value})))
    n))

(defn- build-test! [id]
  (try
    (jank/prepared-binary! id)
    (catch Exception e
      (throw (ex-info (str id " failed to build") {:target id} e)))))

(defn suite! [args]
  (let [tests (vec (select-tests args))
        jobs (job-limit (System/getenv "CVLAB_JOBS"))]
    (when (and env/macos? (empty? args))
      (println "Skipping the ImGui tests: they need Linux"))
    (fixtures/fetch!)
    (models/fetch! {:optional? true})
    ;; Shared libraries must be ready before starting any compiler processes.
    (doseq [flavour (distinct (map (comp :flavour val) tests))]
      (jank/prepare! flavour))
    (doseq [batch (partition-all (min jobs (max 1 (count tests))) tests)]
      (let [builds (mapv (fn [[id]] (future (build-test! id))) batch)
            ;; Wait for every build even if one fails; don't leave compilers running.
            results (mapv #(try @% (catch Exception e e)) builds)]
        (doseq [[[id {:keys [success]}] result] (map vector batch results)]
          (if (instance? Exception result)
            (throw result)
            (check! id success result)))))))
