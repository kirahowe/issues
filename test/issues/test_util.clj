(ns issues.test-util
  "Helpers shared by the test namespaces: fixture copies in temp dirs."
  (:require [babashka.fs :as fs]
            [babashka.process :as process]
            [clojure.string :as str]
            [issues.project :as project]
            [issues.store :as store]))

(def fixtures-dir
  "Fixtures live under test/fixtures; tests run from the repo root."
  (fs/path "test" "fixtures"))

(defn temp-dir
  "Create a fresh temp dir and return its path as a string."
  []
  (str (fs/create-temp-dir {:prefix "issues-test-"})))

(defn copy-fixture
  "Copy test/fixtures/NAME into a fresh temp dir and return that dir's path."
  [name]
  (let [tmp (temp-dir)]
    (fs/copy-tree (fs/path fixtures-dir name) tmp)
    tmp))

(defmacro with-temp
  "Bind SYM to a copy of the fixture NAME, or to a fresh empty temp dir when
  NAME is nil, run BODY, and delete the dir afterwards. Always pass both
  forms (`[tmp \"canonical\"]` or `[tmp nil]`): clj-kondo lints this macro
  as `let`, so the binding vector must have an even count."
  [[sym name] & body]
  `(let [~sym ~(if name `(copy-fixture ~name) `(temp-dir))]
     (try
       ~@body
       (finally
         (fs/delete-tree ~sym)))))

(defn add-criterion!
  "Give issue N in the `.issues` directory DIR a details file with one
  unchecked acceptance criterion, so it can be made ready or started."
  [dir n]
  (let [issue (store/ensure-details! (store/find-issue dir n))]
    (spit (store/details-path issue)
          (str "# " (:title issue) "\n\n## Acceptance criteria\n\n- [ ] It works\n"))))

(defn git!
  "Run git ARGS in DIR with a throwaway identity and no hooks or signing,
  throwing on failure. Returns stdout."
  [dir & args]
  (let [{:keys [exit err out]} (apply process/sh {:dir dir}
                                      "git" "-c" "user.name=t" "-c" "user.email=t@t"
                                      "-c" "commit.gpgsign=false" "-c" "core.hooksPath=/dev/null"
                                      args)]
    (when-not (zero? exit) (throw (ex-info (str "git " (str/join " " args) ": " err) {})))
    out))

(defn worktree-project!
  "Under TMP, a git project `proj` on `main` with TITLES filed and
  committed, plus a worktree `proj.w` on branch `w`. Returns `{:main :w}`
  (their roots)."
  [tmp & titles]
  (let [main (str (fs/path tmp "proj"))
        w (str (fs/path tmp "proj.w"))]
    (fs/create-dirs main)
    (git! main "init" "-q" "-b" "main")
    (project/init! main {:id "proj"})
    (doseq [t titles]
      (let [created (store/create! (str (fs/path main ".issues")) {:title t} "2026-11-01")]
        (add-criterion! (str (fs/path main ".issues")) (:id created))))
    (git! main "add" "-A")
    (git! main "commit" "-q" "-m" "Start")
    (git! main "worktree" "add" "-q" "-b" "w" w)
    {:main main :w w}))
