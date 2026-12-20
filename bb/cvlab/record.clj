(ns cvlab.record
  "Record both traffic feeds concurrently for measurement and annotation.
   Video stays local under target/recordings (gitignored). Each camera gets
   <camera>.ts plus <camera>.edn with wall-clock start and stop, resolution
   and the media time origin.

   MPEG-TS with -copyts keeps the stream's own PTS (:media-start-s) and
   survives an interrupted run. ffmpeg is stopped by wall clock, not -t, so
   both files span the same wall interval. HLS starts a few segments behind
   the live edge, so a file may hold more media seconds than wall seconds;
   never compare :media-start-s across cameras."
  (:require [babashka.fs :as fs]
            [babashka.process :as p]
            [clojure.edn :as edn]
            [clojure.string :as str]))

(defn- resolve-url [url]
  (let [exe (or (not-empty (System/getenv "CVLAB_YT_DLP")) "yt-dlp")
        r (p/sh {:timeout 60000} exe "--no-playlist" "--no-warnings"
                "-f" "bv*[height<=720]/b[height<=720]/bv*/b" "-g" "--" url)]
    (when-not (zero? (:exit r))
      (throw (ex-info (str "yt-dlp failed for " url ": " (str/trim (:err r))) {})))
    (last (str/split-lines (str/trim (:out r))))))

(defn- probe [path]
  (let [r (p/sh "ffprobe" "-v" "error" "-select_streams" "v:0"
                "-show_entries" "stream=width,height,r_frame_rate,start_time:format=duration"
                "-of" "default=noprint_wrappers=1" path)
        kv (into {} (for [line (str/split-lines (:out r))
                          :let [[k v] (str/split line #"=" 2)] :when v] [(keyword k) v]))
        num #(try (Double/parseDouble %) (catch Exception _ nil))]
    {:width (some-> (:width kv) parse-long) :height (some-> (:height kv) parse-long)
     :frame-rate (:r_frame_rate kv)
     :media-start-s (num (:start_time kv)) :duration-s (num (:duration kv))}))

(defn record!
  "Record config cameras for seconds. Args: [config.edn] [seconds] [out-dir]."
  [& [config seconds out]]
  (let [config (edn/read-string (slurp (or config "traffic.edn")))
        seconds (parse-long (or seconds "300"))
        dir (or out (str "target/recordings/" (.format (java.time.LocalDateTime/now)
                                                       (java.time.format.DateTimeFormatter/ofPattern "yyyyMMdd-HHmmss"))))
        cams (for [camera [:fnn :ann] :let [url (get-in config [camera :source :url])] :when url]
               {:camera camera :url url})]
    (fs/create-dirs dir)
    ;; Resolve first so both ffmpeg processes start as close together as possible.
    (let [jobs (doall (for [{:keys [camera url] :as c} cams]
                        (assoc c :media (resolve-url url) :path (str (fs/path dir (str (name camera) ".ts"))))))
          started (doall (for [{:keys [media path] :as j} jobs]
                           (assoc j :wall-start-ms (System/currentTimeMillis)
                                  :proc (p/process {:in :stream :err :string :out :string}
                                                   "ffmpeg" "-hide_banner" "-loglevel" "error" "-y"
                                                   "-i" media "-an" "-c" "copy" "-copyts" "-f" "mpegts" path))))]
      (Thread/sleep (* 1000 seconds))
      (doseq [{:keys [proc]} started]
        (try (doto (:in proc) (.write (.getBytes "q")) (.flush) (.close)) (catch Exception _)))
      (doseq [{:keys [camera url path wall-start-ms proc]} started]
        (let [r (deref proc 30000 nil)
              _ (when-not r (p/destroy-tree proc))
              r (or r @proc)
              meta (merge {:camera camera :url url :file (str (fs/file-name path))
                           :wall-start-ms wall-start-ms :wall-stop-ms (System/currentTimeMillis)
                           :wall-start (str (java.time.Instant/ofEpochMilli wall-start-ms))
                           :requested-s seconds :ffmpeg-exit (:exit r)}
                          (when (fs/exists? path) (probe path)))]
          (spit (str (fs/path dir (str (name camera) ".edn"))) (with-out-str (prn meta)))
          (println (name camera) (pr-str (select-keys meta [:width :height :media-start-s :duration-s :ffmpeg-exit])))
          (when-not (zero? (:exit r))
            (binding [*out* *err*] (println (str/trim (str (:err r))))))))
      (println "recorded into" dir))))
