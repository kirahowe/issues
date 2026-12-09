(ns issues.workspace-cli-test
  "The CLI over a project with several working copies: git worktrees
  standing in for jj workspaces."
  (:require [babashka.fs :as fs]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [issues.cli :as cli]
            [issues.render :as render]
            [issues.store :as store]
            [issues.test-util :as test-util]))

(defn- run [root & args] (cli/run (into ["--dir" root "--edn"] args)))
(defn- dir [root] (str (fs/path root ".issues")))
(defn- on-disk [root n] (store/find-issue (dir root) n))

(defn- set-status! [root n status]
  (store/update! (dir root) n #(assoc % :status status)))

(deftest edits-go-to-the-copy-holding-the-issue
  (test-util/with-temp [tmp nil]
    (let [{:keys [main w]} (test-util/worktree-project! tmp "One" "Two")]
      (set-status! w 1 :review)
      (testing "show from main reads w's copy"
        (let [{:keys [data]} (run main "show" "1")]
          (is (= :review (:status data)))
          (is (= "proj.w" (:workspace data)))))
      (testing "an approval from main lands in w, with the work it judges"
        (let [{:keys [exit warnings]} (run main "approve" "1" "--note" "ship it")]
          (is (= 0 exit))
          (is (some #(str/includes? % "workspace proj.w") warnings))
          (is (= :done (:status (on-disk w 1))))
          (is (= :inbox (:status (on-disk main 1))) "main's own file is untouched")
          (is (str/includes? (store/read-details (on-disk w 1)) "approved: ship it")))))))

(deftest a-stale-copy-writes-from-trunks-state
  (test-util/with-temp [tmp nil]
    (let [{:keys [main w]} (test-util/worktree-project! tmp "One")]
      (store/update! (dir main) 1 #(assoc % :priority :p0))
      (test-util/git! main "commit" "-q" "-am" "Raise one")
      (is (= 0 (:exit (run w "done" "1"))))
      (is (= [:done :p0] ((juxt :status :priority) (on-disk w 1)))
          "w's outdated priority does not come back"))))

(deftest copies-that-disagree-refuse-edits-until-forced
  (test-util/with-temp [tmp nil]
    (let [{:keys [main w]} (test-util/worktree-project! tmp "One")]
      (set-status! w 1 :review)
      (set-status! main 1 :dropped)
      (let [{:keys [exit data]} (run main "done" "1")]
        (is (= 1 exit))
        (is (str/includes? data "changed differently")))
      (is (= 1 (:exit (run main "done" "1" "--force"))) "--force is not the override for this")
      (testing "review needs --here for the conflict, apart from --force for receipts"
        (is (= 1 (:exit (run main "review" "1" "--force"))))
        (is (= 1 (:exit (run main "review" "1" "--here")))))
      (is (= 0 (:exit (run main "done" "1" "--here"))))
      (is (= :done (:status (on-disk main 1))))
      (is (= :review (:status (on-disk w 1)))))))

(deftest start-will-not-take-another-copys-issue
  (test-util/with-temp [tmp nil]
    (let [{:keys [main w]} (test-util/worktree-project! tmp "One" "Two")]
      (is (= 0 (:exit (run w "start" "1"))))
      (testing "from main, the claim in w is visible and refused"
        (let [{:keys [exit data]} (run main "start" "1")]
          (is (= 1 exit))
          (is (str/includes? data "in-progress in workspace proj.w"))))
      (testing "starting it twice in the same copy is refused too"
        (let [{:keys [exit data]} (run w "start" "1")]
          (is (= 1 exit))
          (is (str/includes? data "already in progress here"))))
      (testing "--force takes it over into main"
        (is (= 0 (:exit (run main "start" "1" "--force"))))
        (is (= :in-progress (:status (on-disk main 1))))))))

(deftest next-leaves-another-copys-issue-alone
  (test-util/with-temp [tmp nil]
    (let [{:keys [main w]} (test-util/worktree-project! tmp "One" "Two")]
      (store/update! (dir w) 1 #(assoc % :status :ready :priority :p0))
      (set-status! main 2 :ready)
      (is (= 1 (get-in (run w "next") [:data :issue :id])))
      (is (= 2 (get-in (run main "next") [:data :issue :id]))))))

(deftest add-skips-ids-other-copies-use
  (test-util/with-temp [tmp nil]
    (let [{:keys [main w]} (test-util/worktree-project! tmp "One")]
      (is (= 2 (get-in (run w "add" "Filed in w") [:data :id])))
      (is (= 3 (get-in (run main "add" "Filed in main") [:data :id]))))))

(deftest renumber-resolves-a-collision
  (test-util/with-temp [tmp nil]
    (let [{:keys [main w]} (test-util/worktree-project! tmp "One")]
      ;; Both copies file a 2 before either can see the other's.
      (store/create! (dir main) {:title "Main's two"} "2026-11-02")
      (store/create! (dir w) {:title "W's two"} "2026-11-02")
      (store/update! (dir w) 1 #(assoc % :blocked-by #{2}))
      (test-util/git! main "add" "-A")
      (test-util/git! main "commit" "-q" "-m" "File main's two")
      (is (some #(= :id-collision (:kind %))
                (get-in (run w "doctor") [:data :problems])))
      (testing "main's 2 is trunk's, so it is not the one to move"
        (is (= 1 (:exit (run main "renumber" "2")))))
      (let [{:keys [exit data]} (run w "renumber" "2")]
        (is (= 0 exit))
        (is (= "proj#3" (:to data)))
        (is (= [1] (:rewritten data))))
      (is (= "W's two" (:title (on-disk w 3))))
      (is (nil? (on-disk w 2)))
      (is (= #{3} (:blocked-by (on-disk w 1))))
      (is (empty? (filter #(= :id-collision (:kind %))
                          (get-in (run w "doctor") [:data :problems])))))))

(deftest renumber-asks-which-file-when-one-copy-has-two
  (test-util/with-temp [tmp "canonical"]
    (let [d (dir tmp)
          extra (str (fs/path d "1-another.edn"))]
      (spit extra (slurp (:file (store/find-issue d 1))))
      (let [{:keys [exit data]} (run tmp "renumber" "1")]
        (is (= 1 exit))
        (is (str/includes? data "--file")))
      (let [{:keys [exit data]} (run tmp "renumber" "1" "--file" "1-another.edn")]
        (is (= 0 exit))
        (is (empty? (:rewritten data)) "with two 1s here, no reference is safe to move"))
      (is (not (fs/exists? extra))))))

(deftest prime-briefs-a-session
  (test-util/with-temp [tmp nil]
    (let [{:keys [main w]} (test-util/worktree-project! tmp "One" "Two" "Three")]
      (run w "start" "1")
      (set-status! main 2 :ready)
      (let [{:keys [data] :as result} (run main "prime")]
        (is (= "proj" (:workspace data)))
        (is (= 2 (:copies data)))
        (is (= [[1 "workspace proj.w"]] (map (juxt :id :where) (:in-progress data))))
        (is (= 2 (:id (:next data))))
        (is (str/includes? (render/emit result :human) "Next ready: #2"))))))
