(ns issues.workspace-test
  (:require [babashka.fs :as fs]
            [clojure.test :refer [deftest is testing]]
            [issues.project :as project]
            [issues.snapshot :as snapshot]
            [issues.store :as store]
            [issues.test-util :as test-util]
            [issues.workspace :as workspace]))

;;;; Pure resolution over fabricated layouts

(defn- lay
  "A layout with TRUNK files and COPIES, each `[name local? fork disk]`."
  [trunk & copies]
  {:trunk {:files trunk}
   :copies (vec (for [[name local? fork disk] copies]
                  {:name name :local? local? :fork-files fork :disk disk}))})

(def t1 {"1-a.edn" "a1" "2-b.edn" "b1"})

(deftest a-copy-behind-trunk-changed-nothing
  ;; `w` forked when 2 was b0 and still has b0 on disk; trunk moved to b1.
  (let [old {"1-a.edn" "a1" "2-b.edn" "b0"}
        placed (workspace/resolve-ids (lay t1 ["main" false t1 t1] ["w" true old old]))]
    (is (= {:from :local} (placed 1)))
    (is (= {:from :trunk} (placed 2)) "w sees trunk's 2, not its outdated copy")))

(deftest a-change-in-another-copy-is-the-live-state
  (let [placed (workspace/resolve-ids
                (lay t1 ["main" true t1 t1] ["w" false t1 (assoc t1 "1-a.edn" "a2")]))]
    (is (= {:from :copy :copy "w" :changed-in ["w"]} (placed 1)))
    (is (= {:from :local} (placed 2)))))

(deftest an-uncommitted-details-edit-counts-as-a-change
  (let [disk (assoc t1 "1-a.md" "notes")
        placed (workspace/resolve-ids (lay t1 ["main" true t1 t1] ["w" false t1 disk]))]
    (is (= {:from :copy :copy "w" :changed-in ["w"]} (placed 1)))))

(deftest your-own-change-wins-for-you
  (let [placed (workspace/resolve-ids
                (lay t1 ["main" true t1 (assoc t1 "1-a.edn" "a2")] ["w" false t1 t1]))]
    (is (= {:from :local :changed-in ["main"]} (placed 1)))))

(deftest two-copies-changing-an-issue-differently-conflict
  (let [placed (workspace/resolve-ids
                (lay t1
                     ["main" true t1 t1]
                     ["w1" false t1 (assoc t1 "1-a.edn" "a2")]
                     ["w2" false t1 (assoc t1 "1-a.edn" "a3")]))]
    (is (= {:from :local :changed-in ["w1" "w2"] :problem :workspace-conflict} (placed 1))
        "neither change wins silently")))

(deftest two-copies-making-the-same-change-agree
  (let [same (assoc t1 "1-a.edn" "a2")
        placed (workspace/resolve-ids
                (lay t1 ["main" true t1 t1] ["w1" false t1 same] ["w2" false t1 same]))]
    (is (= {:from :copy :copy "w1" :changed-in ["w1" "w2"]} (placed 1)))))

(deftest a-new-issue-in-a-workspace-shows-everywhere
  (let [placed (workspace/resolve-ids
                (lay t1 ["main" true t1 t1] ["w" false t1 (assoc t1 "3-c.edn" "c1")]))]
    (is (= {:from :copy :copy "w" :changed-in ["w"]} (placed 3)))))

(deftest a-new-issue-reusing-trunks-id-collides
  ;; w forked before trunk filed 2, then filed its own 2.
  (let [fork {"1-a.edn" "a1"}
        w-disk (assoc fork "2-other.edn" "x1")]
    (testing "seen from main, trunk's 2 stands"
      (let [placed (workspace/resolve-ids (lay t1 ["main" true t1 t1] ["w" false fork w-disk]))]
        (is (= {:from :local :changed-in ["w"] :problem :id-collision :colliding ["w"]}
               (placed 2)))))
    (testing "seen from w, its own 2 stands"
      (let [placed (workspace/resolve-ids (lay t1 ["main" false t1 t1] ["w" true fork w-disk]))]
        (is (= :local (:from (placed 2))))
        (is (= :id-collision (:problem (placed 2))))))))

(deftest editing-an-issue-trunk-filed-after-the-fork-is-a-change
  ;; w forked before trunk filed 2, then a write copied trunk's 2 in and
  ;; edited it. Same file name, so it's trunk's issue, changed in w.
  (let [fork {"1-a.edn" "a1"}
        w-disk (assoc fork "2-b.edn" "b2")]
    (testing "seen from main, w holds it"
      (is (= {:from :copy :copy "w" :changed-in ["w"]}
             ((workspace/resolve-ids (lay t1 ["main" true t1 t1] ["w" false fork w-disk])) 2))))
    (testing "seen from w, its own change stands"
      (is (= {:from :local :changed-in ["w"]}
             ((workspace/resolve-ids (lay t1 ["main" false t1 t1] ["w" true fork w-disk])) 2))))))

(deftest an-issue-from-a-shared-branch-is-one-issue
  ;; 3 was filed on a branch both copies sit on, above trunk. Changed
  ;; differently in each, it's a conflict to settle, not two issues.
  (let [shared (assoc t1 "3-c.edn" "c1")
        placed (workspace/resolve-ids
                (lay t1
                     ["main" true t1 t1]
                     ["w1" false t1 shared]
                     ["w2" false t1 (assoc shared "3-c.edn" "c2")]))]
    (is (= :workspace-conflict (:problem (placed 3))))))

(deftest two-workspaces-filing-the-same-id-collide
  (let [placed (workspace/resolve-ids
                (lay t1
                     ["main" true t1 t1]
                     ["w1" false t1 (assoc t1 "3-c.edn" "c1")]
                     ["w2" false t1 (assoc t1 "3-d.edn" "d1")]))]
    (is (= :id-collision (:problem (placed 3))))
    (is (= ["w1" "w2"] (:changed-in (placed 3))))))

(deftest max-id-spans-every-copy-and-trunk
  (is (= 7 (workspace/max-id (lay t1 ["main" true t1 t1]
                                  ["w" false t1 (assoc t1 "7-g.edn" "g" "5-e.md" "e")])))))

(deftest blob-ids-match-git
  (is (= "e69de29bb2d1d6434b8b29ae775ad8c2e48c5391" (workspace/blob-id (byte-array 0))))
  (is (= "ce013625030ba8dba906f756967f9e9ca394464a"
         (workspace/blob-id (.getBytes "hello\n" "UTF-8")))))

;;;; End to end, over real git worktrees

(defn- set-status! [root id status]
  (store/update! (str (fs/path root ".issues")) id #(assoc % :status status)))

(defn- statuses [root]
  (into {} (map (juxt :id (juxt :status :workspace)))
        (:issues (project/read-project {:issues-dir (str (fs/path root ".issues"))}))))

(deftest worktrees-share-live-state
  (test-util/with-temp [tmp nil]
    (let [{:keys [main w]} (test-util/worktree-project! tmp "One" "Two")]
      (testing "an uncommitted start in the worktree shows in main"
        (set-status! w 1 :in-progress)
        (is (= [:in-progress "proj.w"] ((statuses main) 1)))
        (is (= [:in-progress nil] ((statuses w) 1)) "w holds it, so it isn't elsewhere"))

      (testing "a change landed on main reaches the stale worktree"
        (set-status! main 2 :blocked)
        (test-util/git! main "commit" "-q" "-am" "Block two")
        (is (= [:blocked nil] ((statuses w) 2)))
        (is (= :inbox (:status (store/find-issue (str (fs/path w ".issues")) 2)))
            "without touching w's own file"))

      (testing "a change both copies made differently is a conflict"
        (set-status! main 1 :dropped)
        (let [p (project/read-project {:issues-dir (str (fs/path main ".issues"))})]
          (is (= :dropped (:status (first (filter #(= 1 (:id %)) (:issues p))))))
          (is (some #(= :workspace-conflict (:kind %)) (:problems p))))))))

(deftest a-lone-checkout-reads-as-before
  (test-util/with-temp [tmp "canonical"]
    (is (nil? (workspace/layout (str (fs/path tmp ".issues")))))
    (is (not (contains? (project/read-project {:issues-dir (str (fs/path tmp ".issues"))})
                        :workspaces)))))

(deftest a-worktree-is-a-copy-not-a-shadowed-project
  (test-util/with-temp [tmp nil]
    (test-util/worktree-project! tmp "One")
    (let [snap (snapshot/build {:roots [tmp] :max-depth 2 :skip-dirs #{".git"}} {})]
      (is (= ["proj"] (map :id (:projects snap))))
      (is (empty? (:shadowed snap))))))
