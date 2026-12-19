(ns cvlab.overlay
  "Tasks for the project-local jank-imgui overlay (ext/jank-imgui).
  See docs/adr/2026-12-19-jank-imgui-local-overlay.md."
  (:require [babashka.fs :as fs]
            [cheshire.core :as json]
            [cvlab.checks :as checks]
            [cvlab.env :as env]
            [cvlab.jank :as jank]
            [cvlab.tests :as tests]
            [babashka.process :as p]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [edamame.core :as e]))

(def default-root "ext/jank-imgui")

(defn read-units [root]
  (edn/read-string (slurp (str (fs/path root "upstream.edn")))))

(defn- read-forms [text]
  ;; ClojureNative type hints such as ^(:* GLFWwindow) are not readable as Clojure
  ;; metadata. They never span lines, so row numbers stay valid.
  (e/parse-string-all (str/replace text #"\^\(:\*? [^()]*\) " "")
                      {:all true :features #{:clj} :read-cond :allow}))

(defn- line-vec [text] (vec (str/split-lines text)))

(defn- section-before
  "Last `;; - <section> ---` comment line above 1-based `row`."
  [lines row]
  (->> (take (dec row) lines) (filter #(str/starts-with? % ";; - ")) last))

(defn- unit-comment [lines row]
  (when (>= row 2)
    (some->> (nth lines (- row 2)) (re-matches #";; unit: (\S+)") second keyword)))

(defn- definition? [form]
  (and (seq? form) ('#{defn defn- defmacro def} (first form))))

(defn definitions
  "Top-level definitions and `cpp/raw` blocks of the Clojure source `text`.
  Each is {:kind :name :unit :row :end-row :text :section}."
  [text]
  (let [lines (line-vec text)]
    (for [form (read-forms text)
          :let [{:keys [row end-row]} (meta form)
                raw? (and (seq? form) (= 'cpp/raw (first form)))]
          :when (or raw? (definition? form))
          :let [sym (when-not raw? (second form))]]
      {:kind    (if raw? :cpp-raw (keyword (first form)))
       :name    (some-> sym str)
       :unit    (if raw?
                  (unit-comment lines row)
                  (or (:upstream/unit (meta sym)) (:upstream/unit (meta form))))
       :row     row
       :end-row end-row
       :text    (str/join "\n" (subvec lines (dec row) end-row))
       :section (section-before lines row)})))

(defn- clj-files [dir]
  (if (fs/exists? dir)
    (map str (fs/glob dir "**.jank"))
    []))

(defn- upstream-path
  "Staged file -> the upstream file it is pasted into."
  [rel]
  (str/replace rel "imgui/staging/" "imgui/"))

(defn- git-head [dir]
  (let [{:keys [exit out]} @(p/process {:out :string :err :string :dir dir} "git" "rev-parse" "HEAD")]
    (when (zero? exit) (str/trim out))))

(defn staged
  "Definitions in the overlay's staging namespaces, with :file (path relative
  to src/) and :target (the upstream file)."
  [root]
  (let [src (str (fs/path root "src"))]
    (for [file (clj-files (fs/path src "imgui/staging"))
          :let [rel (str (fs/relativize src file))]
          d (definitions (slurp file))]
      (assoc d :file rel :target (upstream-path rel)))))

(defn check
  "Returns {:errors [...] :warnings [...]}. `upstream-src` is jank-imgui's src dir."
  [{:keys [root upstream-src]}]
  (let [{:keys [units base]} (read-units root)
        src (str (fs/path root "src"))
        errors (atom []) warnings (atom [])
        err! #(swap! errors conj %) warn! #(swap! warnings conj %)]
    (doseq [file (clj-files src)
            :let [rel (str (fs/relativize src file))]]
      (when (fs/exists? (fs/path upstream-src rel))
        (err! (str rel ": shadows the upstream file of the same name"))))
    (doseq [{:keys [file name unit kind row target]} (staged root)
            :let [where (str file ":" row)]]
      (cond
        (nil? unit) (err! (str where ": " (or name "cpp/raw") " has no :upstream/unit"
                               (when (= kind :cpp-raw) " (add a `;; unit: <unit>` line above)")))
        (not (contains? units unit)) (err! (str where ": unit " unit " is not in upstream.edn")))
      (when (and unit (contains? units unit) name)
        (let [upstream-file (fs/path upstream-src target)
              exists? (and (fs/exists? upstream-file)
                           (some #(= name (:name %)) (definitions (slurp (str upstream-file)))))
              replaces (set (map str (:replaces (units unit))))]
          (cond
            (and exists? (not (replaces name)))
            (warn! (str where ": upstream now defines " name "; drop ours or add it to :replaces"))
            (and (replaces name) (not exists?))
            (warn! (str where ": :replaces lists " name " but upstream has no such var"))))))
    (doseq [[unit {:keys [files]}] units
            f files]
      (cond
        (not (fs/exists? (fs/path root f))) (err! (str "unit " unit ": missing file " f))
        (fs/exists? (fs/path upstream-src (str/replace-first f "src/" "")))
        (err! (str "unit " unit ": " f " already exists upstream"))))
    (when-let [head (git-head (str (fs/parent upstream-src)))]
      (when (not= head base)
        (warn! (str "upstream HEAD is " (subs head 0 7) ", overlay base is " (subs base 0 7)
                    ": rebase the staged forms"))))
    {:errors @errors :warnings @warnings}))

(defn upstream-src [] (env/imgui-src))

(defn locked-rev
  "Revision of flake input `input` in flake.lock."
  [lock input]
  (get-in (json/parse-string (slurp lock)) ["nodes" input "locked" "rev"]))

(defn check! []
  (let [{:keys [errors warnings]} (check {:root default-root :upstream-src (upstream-src)})
        pinned (locked-rev "flake.lock" "jank-imgui")
        {:keys [base]} (read-units default-root)
        errors (cond-> errors
                 (not= pinned base)
                 (conj (str "flake.lock pins jank-imgui " pinned " but upstream.edn base is " base)))]
    (doseq [w warnings] (println "warning:" w))
    (doseq [x errors] (println "error:" x))
    (when (seq errors) (System/exit 1))
    (println "Overlay check passed")))

(defn test!
  "Boundary and overlay checks, the headless tests, and an AOT build of e04."
  []
  (checks/boundary!)
  (check!)
  (tests/suite! ["overlay-test"])
  (jank/build! "e04"))

(defn status! []
  (let [{:keys [units base]} (read-units default-root)
        defs (group-by :unit (staged default-root))]
    (println "base" base)
    (doseq [[k {:keys [title status files pr commit]}] units]
      (println (format "%-13s %-10s %2d forms%s  %s%s" (name k) (name status)
                       (count (defs k)) (if files (str " +" (count files) " file(s)") "")
                       title (str (when pr (str "  " pr)) (when commit (str "  " commit))))))))

;; --- bb overlay:branch -------------------------------------------------

(defn- git [dir & args]
  (let [{:keys [exit out err]} @(apply p/process {:out :string :err :string :dir (str dir)} "git" args)]
    (when-not (zero? exit)
      (throw (ex-info (str "git " (str/join " " args) " failed: " (str/trim err)) {})))
    (str/trim out)))

(defn- self-calls? [{:keys [name text]}]
  (boolean (re-find (re-pattern (str "(?<![\\w.-])ui/" (java.util.regex.Pattern/quote name) "(?![\\w*?!-])")) text)))

(defn- unqualify [text]
  (str/replace text #"(?<![\w.-])ui/" ""))

(defn- section-end
  "Index at which to insert at the end of the section whose comment is `section`."
  [lines section]
  (let [starts (keep-indexed #(when (= (str/trim %2) (str/trim section)) %1) lines)]
    (when (= 1 (count starts))
      (let [i (first starts)
            next-section (->> (range (inc i) (count lines))
                              (filter #(str/starts-with? (nth lines %) ";; - "))
                              first)
            end (or next-section (count lines))]
        (loop [end end]
          (if (and (> end (inc i)) (str/blank? (nth lines (dec end)))) (recur (dec end)) end))))))

(defn- paste!
  "Returns :replaced, :inserted or :manual."
  [file {:keys [name text section] :as form} replaces]
  (let [text (unqualify text)
        content (slurp file)
        lines (line-vec content)
        existing (first (filter #(= name (:name %)) (definitions content)))]
    (cond
      (and name (replaces name) (self-calls? form)) :manual
      (and name (replaces name) existing)
      (do (spit file (str (str/join "\n" (concat (subvec lines 0 (dec (:row existing)))
                                                 [text]
                                                 (subvec lines (:end-row existing))))
                          "\n"))
          :replaced)
      (and (not (and name (replaces name))) section (section-end lines section))
      (let [i (section-end lines section)]
        (spit file (str (str/join "\n" (concat (subvec lines 0 i) ["" text] (subvec lines i))) "\n"))
        :inserted)
      :else :manual)))

(defn- example-sections [unit]
  (let [lines (line-vec (slurp (str (fs/path default-root "examples/e04_overlay.jank"))))
        marker? #(re-find #"^\s*;; unit: " %)]
    (->> lines
         (partition-by marker?)
         (partition 2)
         (filter (fn [[[m] _]] (str/includes? m (name unit))))
         (mapcat (fn [[m body]] (concat m body))))))

(defn branch!
  "Prepare local branch cvlab/<unit> in the jank-imgui checkout. Never commits."
  [unit-name]
  (let [unit (keyword unit-name)
        {:keys [units base]} (read-units default-root)
        spec (or (units unit) (throw (ex-info "unknown unit" {:unit unit :units (keys units)})))
        repo (fs/parent (upstream-src))
        branch (str "cvlab/" (name unit))]
    (when-not (fs/writable? repo)
      (throw (ex-info "jank-imgui is the read-only pinned source; set JANK_IMGUI_SRC to a git checkout's src"
                      {:repo (str repo)})))
    (when-not (str/blank? (git repo "status" "--porcelain"))
      (throw (ex-info "jank-imgui work tree is dirty; refusing" {:repo (str repo)})))
    (git repo "checkout" "-b" branch base)
    (doseq [f (:files spec)]
      (let [dest (fs/path repo f)]
        (fs/create-dirs (fs/parent dest))
        (fs/copy (fs/path default-root f) dest {:replace-existing true})
        (println "copied" f)))
    (let [replaces (set (map str (:replaces spec)))
          forms (filter #(= unit (:unit %)) (staged default-root))
          by-file (group-by :target forms)
          manual (atom [])]
      (doseq [[target fs'] by-file
              form fs'
              :let [result (paste! (str (fs/path (upstream-src) target)) form replaces)]]
        (println (name result) (or (:name form) "cpp/raw") "->" target)
        (when (= :manual result) (swap! manual conj form)))
      (when (seq @manual)
        (println "\nPaste these by hand (no unique section, or they call the upstream var they replace):")
        (doseq [{:keys [target section text name]} @manual]
          (println (str "\n;; " target " under " (or section "(any section)") " [" name "]"))
          (println (unqualify text)))))
    (when-let [paths (:quickdoc spec)]
      (let [bb-edn (fs/path repo "bb.edn")
            old (slurp (str bb-edn))
            anchor "\"src/imgui/backend/glfw_opengl2.jank\"]"]
        (if (and (str/includes? old anchor) (not-every? #(str/includes? old %) paths))
          (do (spit (str bb-edn)
                    (str/replace old anchor
                                 (str "\"src/imgui/backend/glfw_opengl2.jank\""
                                      (apply str (for [pth paths] (str "\n                                       \"" pth "\"")))
                                      "]")))
              (println "added quickdoc paths to bb.edn; run `bb quickdoc` there to regenerate API.md"))
          (println "bb.edn quickdoc paths: add by hand" paths))))
    (when-let [sections (seq (example-sections unit))]
      (println "\nExample sections for the PR text (examples/e04_overlay.jank):")
      (run! println sections))
    (println)
    (println (git repo "diff" "--stat"))
    (println "On branch" branch "- nothing committed or pushed.")))
