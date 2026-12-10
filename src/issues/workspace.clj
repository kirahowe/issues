(ns issues.workspace
  "Every working copy of a project (jj workspaces and git worktrees) and
  which copy holds each issue's live state.

  Each copy has its own `.issues/`, versioned with its code, so a status
  change made in one copy is invisible from the others until it lands.
  This namespace reconciles them without moving anything out of the
  files:

  - Trunk's copy is the baseline. A working copy *changed* an issue when
    its file on disk (edn or details) differs from the blob at the commit
    where that copy forked from trunk, so uncommitted edits count. A copy
    that is merely behind trunk changed nothing, and its outdated files
    are ignored.
  - An issue's live state is trunk's, unless a copy changed it, in which
    case it is that copy's. When copies disagree, the copy you are in
    wins, and the disagreement is reported.
  - Ids are resolved the same way, so a new issue filed in a workspace
    shows everywhere, and one that reuses an id another copy already
    holds is reported as a collision.

  Only reads happen here: jj runs with `--ignore-working-copy`, so no
  workspace is ever snapshotted, and git only reads objects. A project
  with a single working copy, or no usable VCS, gets no layout and is
  read exactly as before.

  Every path taken or returned is a plain string."
  (:require [babashka.fs :as fs]
            [babashka.process :as process]
            [clojure.string :as str]
            [issues.store :as store]))

;;;; Git blob ids

(defn blob-id
  "The git blob id (hex SHA-1) of the bytes BS, as `git hash-object`
  computes it."
  [^bytes bs]
  (let [md (java.security.MessageDigest/getInstance "SHA-1")]
    (.update md (.getBytes (str "blob " (alength bs) "\u0000") "UTF-8"))
    (.update md bs)
    (format "%040x" (BigInteger. 1 (.digest md)))))

(def ^:private copy-file-pattern
  "An issue's edn or details file name: a leading id, `-`, anything."
  #"^(\d+)-.*\.(edn|md)$")

(defn file-id
  "The issue id of an edn or details file NAME, or nil."
  [name]
  (when-let [[_ n] (re-matches copy-file-pattern name)]
    (parse-long n)))

(defn disk-files
  "Map of file name -> blob id for the issue edn and details files
  directly in ISSUES-DIR. `{}` when the directory is missing."
  [issues-dir]
  (if-not (fs/directory? issues-dir)
    {}
    (into {}
          (for [p (fs/list-dir issues-dir)
                :let [name (str (fs/file-name p))]
                :when (and (file-id name) (fs/regular-file? p))]
            [name (blob-id (fs/read-all-bytes p))]))))

;;;; Running jj and git

(defn- run
  "Run ARGS in DIR, returning stdout when the command exits 0, else nil.
  A missing executable is nil too. OPTS may carry `:in` and `:out`."
  ([dir args] (run dir args {}))
  ([dir args opts]
   (try
     (let [{:keys [exit out]} (apply process/sh (merge {:dir dir :err :string} opts) args)]
       (when (zero? exit) out))
     (catch java.io.IOException _ nil))))

(defn- lines [s] (remove str/blank? (str/split-lines (or s ""))))

(def ^:private null-commit (apply str (repeat 40 "0")))

(defn- jj [root & args]
  (run root (into ["jj" "--ignore-working-copy" "--no-pager" "--color" "never"] args)))

(defn- git [git-dir & args]
  (run (str (fs/parent git-dir)) (into ["git" "--git-dir" git-dir] args)))

(defn vcs-root
  "The nearest directory at or above DIR holding `.jj` or `.git`, as
  `{:root :vcs}` (`:jj` wins when both are there), or nil."
  [dir]
  (loop [d (fs/absolutize dir)]
    (when d
      (cond
        (fs/directory? (fs/path d ".jj")) {:root (str d) :vcs :jj}
        (fs/exists? (fs/path d ".git")) {:root (str d) :vcs :git}
        :else (recur (fs/parent d))))))

(defn- jj-copies
  "jj's workspaces of the repo at ROOT, plus its git dir and trunk (the
  local `main`, `master` or `trunk` bookmark, else `trunk()`), or nil when
  jj can't say, the repo isn't backed by git, or trunk is the root commit
  (none configured)."
  [root]
  (let [ws (jj root "workspace" "list" "-T"
               "name ++ \"\\t\" ++ self.root() ++ \"\\t\" ++ self.target().commit_id() ++ \"\\n\"")
        git-dir (some-> (jj root "git" "root") str/trim)
        head-of #(some-> (jj root "log" "--no-graph" "-r" % "-T" "commit_id ++ \"\\n\"")
                         lines first)
        ;; Work lands in the local trunk bookmark, often well ahead of its
        ;; remote, so prefer it over `trunk()`, which reads the remote.
        trunk (or (head-of (str "latest(bookmarks(exact:\"main\") | bookmarks(exact:\"master\")"
                                " | bookmarks(exact:\"trunk\"))"))
                  (head-of "trunk()"))]
    (when (and ws (seq git-dir) trunk (not= trunk null-commit))
      {:vcs :jj
       :git-dir git-dir
       :trunk trunk
       :copies (for [line (lines ws)
                     :let [[name path head] (str/split line #"\t")]]
                 {:name name :root path :head head})})))

(defn- git-copies
  "The worktrees of the git repo at ROOT, plus its git dir and trunk
  (`main`, else `master`, else the main worktree's HEAD), or nil."
  [root]
  (let [git-dir (some-> (run root ["git" "rev-parse" "--path-format=absolute" "--git-common-dir"])
                        str/trim)
        listing (when (seq git-dir) (git git-dir "worktree" "list" "--porcelain"))
        copies (for [block (str/split (or listing "") #"\n\n")
                     :let [fields (into {} (for [l (lines block)
                                                 :let [[k v] (str/split l #" " 2)]]
                                             [k v]))]
                     :when (and (fields "worktree") (fields "HEAD")
                                (not (contains? fields "bare")))]
                 {:name (str (fs/file-name (fields "worktree")))
                  :root (fields "worktree")
                  :head (fields "HEAD")})
        trunk (or (some #(some-> (git git-dir "rev-parse" "--verify" "--quiet" (str % "^{commit}"))
                                 str/trim not-empty)
                        ["refs/heads/main" "refs/heads/master"])
                  (:head (first copies)))]
    (when (and (seq copies) trunk)
      {:vcs :git :git-dir git-dir :trunk trunk :copies copies})))

(defn- tree-files
  "Map of file name -> blob id for the issue files in REL (a directory
  relative to the repo root) at COMMIT. `{}` when COMMIT has none."
  [git-dir commit rel]
  (into {}
        (for [line (lines (git git-dir "ls-tree" commit "--" (str rel "/")))
              :let [[meta path] (str/split line #"\t" 2)
                    [_ type blob] (str/split meta #" ")
                    name (str (fs/file-name path))]
              :when (and (= "blob" type) (file-id name))]
          [name blob])))

(defn- parse-batch
  "Blob id -> text from the bytes `git cat-file --batch` printed."
  [^bytes bs]
  (loop [at 0 acc {}]
    (let [nl (loop [i at] (cond (>= i (alength bs)) nil
                                (= 10 (aget bs i)) i
                                :else (recur (inc i))))]
      (if-not nl
        acc
        (let [[id type size] (str/split (String. bs at (- nl at) "UTF-8") #" ")]
          (if (= "blob" type)
            (let [n (parse-long size)
                  start (inc nl)]
              (recur (+ start n 1)
                     (assoc acc id (String. bs start n "UTF-8"))))
            (recur (inc nl) acc)))))))

(defn blob-texts
  "Blob id -> text for every id in IDS, read from GIT-DIR in one call."
  [git-dir ids]
  (if (empty? ids)
    {}
    (let [out (run (str (fs/parent git-dir))
                   ["git" "--git-dir" git-dir "cat-file" "--batch"]
                   {:in (str (str/join "\n" ids) "\n") :out :bytes})]
      (if out (parse-batch out) {}))))

(defn- on-disk
  "Copy C with what its `.issues/` holds on disk: `:disk` (name -> blob)
  and `:mtimes` (name -> ms)."
  [{dir :issues-dir :as c}]
  (assoc (select-keys c [:name :root :issues-dir])
         :disk (disk-files dir)
         :mtimes (into {} (for [p (fs/list-dir dir)
                                :let [n (str (fs/file-name p))]
                                :when (file-id n)]
                            [n (.toMillis (fs/last-modified-time p))]))))

(defn layout
  "Every working copy of the project whose `.issues/` is ISSUES-DIR, or
  nil when it has only one, or its VCS can't be read:

      {:vcs :jj | :git
       :git-dir \"/…/.git\"
       :trunk {:commit sha :files {name blob}}
       :copies [{:name :root :issues-dir :local? :fork sha
                 :fork-files {name blob} :disk {name blob} :mtimes {name ms}}]}

  `:local?` marks the copy ISSUES-DIR is in. Copies whose directory is
  gone are left out."
  [issues-dir]
  (let [issues-dir (str (fs/absolutize issues-dir))]
    (when-let [{:keys [root vcs]} (vcs-root (fs/parent issues-dir))]
      (when-let [{:keys [git-dir trunk copies] :as found}
                 (case vcs :jj (jj-copies root) :git (git-copies root))]
        (let [here (str (fs/canonicalize root))
              rel (str (fs/relativize root issues-dir))
              copies (->> copies
                          (map #(assoc % :issues-dir (str (fs/path (:root %) rel))))
                          (filter #(fs/directory? (:issues-dir %))))]
          (when (and (> (count copies) 1)
                     (some #(= here (str (fs/canonicalize (:root %)))) copies))
            (let [trees (memoize #(tree-files git-dir % rel))
                  fork #(some-> (git git-dir "merge-base" trunk %) str/trim not-empty)]
              {:vcs (:vcs found)
               :git-dir git-dir
               :trunk {:commit trunk :files (trees trunk)}
               :copies (vec (for [c copies
                                  :let [f (or (fork (:head c)) trunk)]]
                              (assoc (on-disk c)
                                     :local? (= here (str (fs/canonicalize (:root c))))
                                     :fork f
                                     :fork-files (trees f))))})))))))

;;;; Resolving live state (pure)

(defn- files-for
  "The entries of FILES (name -> blob) belonging to issue ID, as
  `{:edn [name blob] :md [name blob]}`."
  [files id]
  (reduce-kv (fn [acc name blob]
               (if (= id (file-id name))
                 (assoc acc (if (str/ends-with? name ".edn") :edn :md) [name blob])
                 acc))
             {} files))

(defn- content-key
  "What identifies an issue's content regardless of file name: its edn and
  details blob ids."
  [entry]
  [(second (:edn entry)) (second (:md entry))])

(defn changed-ids
  "Ids of the issues a copy changed: an edn or details file on DISK that is
  new, or differs from FORK-FILES. A deleted file changes nothing."
  [disk fork-files]
  (into #{} (keep (fn [[name blob]]
                    (when (not= blob (get fork-files name)) (file-id name))))
        disk))

(defn resolve-ids
  "Where each issue's live state is, from LAYOUT (see `layout`). Returns
  id -> one of

      {:from :local}                     the copy you are in
      {:from :trunk}                     trunk, differing from your copy
      {:from :copy :copy name}           another working copy
      {:from :absent}                    nowhere live (only in stale copies)

  each with `:changed-in` [names] when copies changed it and, when they
  disagree, `:problem` `:workspace-conflict` (two copies changed one issue
  differently) or `:id-collision` (a copy filed a new issue under an id
  trunk or another copy already uses), with `:colliding` naming the copies
  whose new issue clashes with trunk's."
  [{:keys [trunk copies]}]
  (let [local (first (filter :local? copies))
        trunk-files (:files trunk)
        ids (into (set (keep file-id (keys trunk-files)))
                  (mapcat #(keep file-id (keys (:disk %))))
                  copies)
        changed (into {} (for [c copies]
                           [(:name c) (changed-ids (:disk c) (:fork-files c))]))]
    (into {}
          (for [id ids]
            (let [at-trunk (files-for trunk-files id)
                  in-local (files-for (:disk local) id)
                  owners (for [c copies
                               :when (contains? (changed (:name c)) id)]
                           (let [entry (files-for (:disk c) id)]
                             {:name (:name c)
                              :local? (:local? c)
                              :new? (empty? (files-for (:fork-files c) id))
                              :edn-name (first (:edn entry))
                              :key (content-key entry)}))
                  ;; The edn file name says which issue a file is: the id and
                  ;; slug are fixed when it is filed. A copy can hold an issue
                  ;; its fork point lacks without having filed it, because a
                  ;; write copied it in from trunk or it came from a branch the
                  ;; copies share. So only a new file under a different name
                  ;; from trunk's is a collision with trunk's issue.
                  colliding (filter #(and (:new? %) (seq at-trunk)
                                          (not= (:edn-name %) (first (:edn at-trunk)))
                                          (not= (:key %) (content-key at-trunk)))
                                    owners)
                  owners (remove (set colliding) owners)
                  distinct-keys (distinct (map :key owners))
                  holder (first (sort-by :name owners))
                  baseline (cond
                             (empty? at-trunk) (if (seq in-local) {:from :local} {:from :absent})
                             (= (content-key at-trunk) (content-key in-local)) {:from :local}
                             :else {:from :trunk})
                  problem (cond
                            (or (seq colliding)
                                (> (count (distinct (keep :edn-name owners))) 1))
                            :id-collision
                            (> (count distinct-keys) 1) :workspace-conflict)
                  ;; Your own copy always wins for you. Otherwise, in a
                  ;; conflict nobody's change wins silently: you see trunk's.
                  where (cond
                          (some :local? (concat owners colliding)) {:from :local}
                          problem baseline
                          holder {:from :copy :copy (:name holder)}
                          :else baseline)]
              [id (cond-> where
                    (seq (concat owners colliding))
                    (assoc :changed-in (vec (sort (map :name (concat owners colliding)))))
                    problem (assoc :problem problem)
                    (seq colliding) (assoc :colliding (vec (sort (map :name colliding)))))])))))

(defn ids
  "Every issue id used in any copy of LAYOUT or at its trunk."
  [{:keys [trunk copies]}]
  (set (keep file-id (concat (keys (:files trunk)) (mapcat (comp keys :disk) copies)))))

(defn max-id
  "The highest issue id in any copy of LAYOUT or at its trunk, or 0."
  [lay]
  (apply max 0 (ids lay)))

(defn local-changes
  "Ids of the issues the local copy of LAYOUT changed since it forked from
  trunk."
  [{:keys [copies]}]
  (let [local (first (filter :local? copies))]
    (changed-ids (:disk local) (:fork-files local))))

;;;; Building the issues you see

(def quiet-days
  "A copy that last touched an issue it holds this many days ago, or more,
  is reported as quiet: its change may never land."
  7)

(defn- copy-issue
  "Issue ID as the copy C has it on disk, or nil."
  [c id]
  (when-let [[name _] (:edn (files-for (:disk c) id))]
    (store/read-issue (str (fs/path (:issues-dir c) name)))))

(defn- trunk-issue
  "Issue ID as trunk has it, its edn and details text from TEXTS (blob id
  -> text), placed at the file it would occupy in LOCAL's copy. Carries
  `:trunk-text` so details read from trunk rather than a stale local file."
  [local trunk-files texts id]
  (let [{[edn-name edn-blob] :edn [md-name md-blob] :md} (files-for trunk-files id)
        local-entry (files-for (:disk local) id)
        ;; Write into the local file of the same id when there is one, so
        ;; a slug renamed on trunk does not leave two files behind.
        file-name (or (first (:edn local-entry)) edn-name)
        path (str (fs/path (:issues-dir local) file-name))]
    (-> (store/parse-issue path (get texts edn-blob ""))
        (assoc :trunk-text {:edn (get texts edn-blob)
                            :md (when md-blob (get texts md-blob))
                            :edn-name edn-name
                            :md-name md-name}))))

(defn- problem-for
  [project-id id {:keys [problem changed-in colliding]}]
  (case problem
    :workspace-conflict
    {:kind :workspace-conflict :severity :warning :id id :copies changed-in
     :msg (str "issue " id " was changed differently in " (str/join " and " changed-in)
               "; edits to it are refused until one copy is brought in line (or pass --here)")}
    :id-collision
    {:kind :id-collision :severity :error :id id :copies changed-in
     :msg (str project-id "#" id " names different issues in "
               (str/join ", " (cond->> changed-in (seq colliding) (cons "trunk")))
               "; run `issues renumber " id "` in "
               (if (seq colliding) (str/join " and " colliding) "all but one of them"))}))

(defn overlay
  "The issues of a project as every copy should see them: LOCAL-ISSUES
  (read from the copy you are in) reconciled against LAYOUT. TEXTS is a
  function from blob ids to `{id text}`, for trunk content the local copy
  lacks. NOW is the current time in ms. Returns `{:issues :problems
  :workspaces}`.

  Each issue keeps `:file`/`:dir` pointing at the copy holding its live
  state, so reading its details and writing to it both reach that copy.
  Runtime keys added: `:workspace` (the holding copy's name, when it isn't
  yours), `:changed-in`, `:conflict` (true when copies disagree) and
  `:trunk-text`."
  [project-id local-issues lay texts now]
  (let [placement (resolve-ids lay)
        copies (:copies lay)
        local (first (filter :local? copies))
        by-name (into {} (map (juxt :name identity)) copies)
        local-by-id (into {} (map (juxt :id identity)) local-issues)
        trunk-files (get-in lay [:trunk :files])
        needed (for [[id {:keys [from]}] placement
                     :when (= :trunk from)
                     :let [{:keys [edn md]} (files-for trunk-files id)]
                     blob [(second edn) (second md)]
                     :when blob]
                 blob)
        texts (texts (distinct needed))
        issues (for [[id {:keys [from copy changed-in problem]}] (sort-by key placement)
                     :let [issue (case from
                                   :local (get local-by-id id)
                                   :trunk (trunk-issue local trunk-files texts id)
                                   :copy (some-> (copy-issue (by-name copy) id)
                                                 (assoc :workspace copy))
                                   :absent nil)]
                     :when issue]
                 (cond-> issue
                   (seq changed-in) (assoc :changed-in changed-in)
                   problem (assoc :conflict true)))
        conflicts (for [[id p] (sort-by key placement)
                        :when (:problem p)]
                    (problem-for project-id id p))
        quiet (for [[id {:keys [from copy]}] (sort-by key placement)
                    :when (= :copy from)
                    :let [c (by-name copy)
                          touched (apply max 0 (for [[n ms] (:mtimes c)
                                                     :when (= id (file-id n))]
                                                 ms))
                          days (quot (- now touched) 86400000)]
                    :when (and (pos? touched) (>= days quiet-days))]
                {:kind :quiet-workspace :severity :warning :id id :copy copy
                 :msg (str "issue " id " lives in workspace " copy ", untouched for "
                           days " days; land or drop that change, or it may be lost")})]
    {:issues (vec issues)
     :problems (vec (concat conflicts quiet))
     :workspaces (vec (for [c copies]
                        {:name (:name c) :root (:root c) :local? (:local? c)
                         :holds (count (filter #(and (= :copy (:from %)) (= (:name c) (:copy %)))
                                               (vals placement)))}))}))

(defn read-overlay
  "`overlay` for the project at ISSUES-DIR given its LOCAL-ISSUES, or nil
  when it has a single working copy."
  [project-id issues-dir local-issues]
  (when-let [lay (layout issues-dir)]
    (overlay project-id local-issues lay
             #(blob-texts (:git-dir lay) %)
             (System/currentTimeMillis))))
