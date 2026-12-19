(ns cvlab.overlay-test
  (:require [babashka.fs :as fs]
            [clojure.test :refer [deftest is]]
            [cvlab.checks :as checks]
            [cvlab.overlay :as overlay]))

(def upstream-ui "(ns imgui.ui)\n\n;; - Widgets: main ---\n\n(defn button [x] x)\n\n;; - Layout ---\n\n(defn same-line [] 1)\n")

(defn- write! [dir rel text]
  (let [path (fs/path dir rel)]
    (fs/create-dirs (fs/parent path))
    (spit (str path) text)))

(defn- fixture
  "Overlay + upstream trees in a temp dir; returns args for overlay/check."
  [dir {:keys [staged extra]}]
  (write! dir "upstream/src/imgui/ui.jank" upstream-ui)
  (write! dir "ov/upstream.edn"
          (pr-str {:base "0000000" :units {:u {:title "t" :status :staged}}}))
  (write! dir "ov/src/imgui/staging/ui.jank" staged)
  (doseq [[rel text] extra] (write! dir (str "ov/" rel) text))
  {:root (str (fs/path dir "ov")) :upstream-src (str (fs/path dir "upstream/src"))})

(defn- errors [dir spec] (:errors (overlay/check (fixture dir spec))))

(deftest accepts-a-tagged-additive-overlay
  (fs/with-temp-dir [dir {}]
    (is (empty? (errors dir {:staged "(ns imgui.staging.ui)\n(defn ^{:upstream/unit :u} extra [] 1)\n"})))))

(deftest rejects-missing-or-unregistered-units
  (fs/with-temp-dir [dir {}]
    (let [errs (errors dir {:staged "(ns imgui.staging.ui)\n(defn plain [] 1)\n(defn ^{:upstream/unit :nope} other [] 1)\n"})]
      (is (some #(re-find #"plain has no :upstream/unit" %) errs))
      (is (some #(re-find #"unit :nope is not in upstream.edn" %) errs)))))

(deftest rejects-shadowing-an-upstream-file
  (fs/with-temp-dir [dir {}]
    (let [errs (errors dir {:staged "(ns imgui.staging.ui)"
                            :extra {"src/imgui/ui.jank" "(ns imgui.ui)"}})]
      (is (some #(re-find #"imgui/ui.jank: shadows" %) errs)))))

(deftest warns-when-upstream-gained-a-staged-var
  (fs/with-temp-dir [dir {}]
    (let [spec {:staged "(ns imgui.staging.ui)\n(defn ^{:upstream/unit :u} button [x] x)\n"}
          {:keys [errors warnings]} (overlay/check (fixture dir spec))]
      (is (empty? errors))
      (is (some #(re-find #"upstream now defines button" %) warnings)))))

(deftest boundary-rejects-application-references
  (fs/with-temp-dir [dir {}]
    (write! dir "ov/a.jank" "(ns a (:require [cvlab.vision :as cv]))")
    (is (seq (checks/violations [(str (fs/path dir "ov/a.jank"))] #"(?i)\b(?:cvlab|opencv)")))))

(deftest definitions-record-their-section
  (let [text "(ns imgui.ui)\n\n;; - Widgets: main ---\n\n(defn button [x] x)\n\n;; - Layout ---\n\n(defn same-line [] 1)\n"
        defs (overlay/definitions text)]
    (is (= ["button" "same-line"] (map :name defs)))
    (is (= ";; - Widgets: main ---" (:section (first defs))))
    (is (= ";; - Layout ---" (:section (second defs))))))

(deftest locked-rev-reads-flake-input
  (fs/with-temp-dir [dir {}]
    (write! dir "flake.lock" "{\"nodes\":{\"jank-imgui\":{\"locked\":{\"rev\":\"abc\"}}}}")
    (is (= "abc" (overlay/locked-rev (str (fs/path dir "flake.lock")) "jank-imgui")))
    (is (nil? (overlay/locked-rev (str (fs/path dir "flake.lock")) "cljn-qt")))))

(deftest flake-pins-the-overlay-base
  (is (= (:base (overlay/read-units overlay/default-root))
         (overlay/locked-rev "flake.lock" "jank-imgui"))))
