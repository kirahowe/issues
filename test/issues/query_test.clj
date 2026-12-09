(ns issues.query-test
  (:require [clojure.test :refer [deftest is testing]]
            [issues.query :as query]))

(defn- issue
  [id status priority & {:as more}]
  (merge {:id id :project "p" :title (str "Issue " id) :status status :type :feature
          :priority priority :tags #{} :blocked-by #{} :related #{}}
         more))

(deftest next-issue-picks-priority-then-id
  (let [issues [(issue 1 :ready :p1) (issue 2 :ready :p0) (issue 3 :ready :p0)]]
    (is (= 2 (:id (query/next-issue issues))))))

(deftest next-issue-skips-open-blockers-only
  (testing "an open blocker hides the issue"
    (is (= 3 (:id (query/next-issue [(issue 1 :in-progress :p2)
                                     (issue 2 :ready :p0 :blocked-by #{1})
                                     (issue 3 :ready :p1)])))))
  (testing "a done blocker does not"
    (is (= 2 (:id (query/next-issue [(issue 1 :done :p2)
                                     (issue 2 :ready :p0 :blocked-by #{1})
                                     (issue 3 :ready :p1)])))))
  (testing "a missing blocker does not"
    (is (= 2 (:id (query/next-issue [(issue 2 :ready :p0 :blocked-by #{99})
                                     (issue 3 :ready :p1)])))))
  (testing "blockers resolve within the issue's own project"
    (is (= 2 (:id (query/next-issue [(issue 1 :in-progress :p0 :project "other")
                                     (issue 2 :ready :p0 :blocked-by #{1})]))))))

(deftest next-issue-nil-when-nothing-ready
  (is (nil? (query/next-issue [(issue 1 :inbox :p0) (issue 2 :done :p0)])))
  (is (nil? (query/next-issue []))))

(deftest sort-orders
  (let [issues [(issue 1 :done :p0) (issue 2 :ready :p2) (issue 3 :inbox :p3)
                (issue 4 :ready :p0) (issue 5 :ready :p2 :project "a")]]
    (is (= [3 4 5 2 1] (map :id (query/sort-issues issues))))
    (is (= [1 4 5 2 3] (map :id (query/by-priority issues))))))

(deftest attention-buckets
  (let [{:keys [kira claude blocked]}
        (query/attention [(issue 1 :review :p1) (issue 2 :inbox :p0) (issue 3 :ready :p2)
                          (issue 4 :blocked :p1) (issue 5 :done :p0)])]
    (is (= [1] (map :id kira)))
    (is (= [2 3] (map :id claude)))
    (is (= [4] (map :id blocked)))))

(deftest counts-cover-every-status
  (let [c (query/counts [(issue 1 :ready :p0) (issue 2 :ready :p0) (issue 3 :done :p0)])]
    (is (= 2 (:ready c)))
    (is (= 1 (:done c)))
    (is (= 0 (:inbox c)))
    (is (= 3 (:total c)))
    (is (= 0 (:total (query/counts []))))))

(deftest matches-and-filter
  (let [i (issue 1 :ready :p1 :tags #{"crypto"} :title "Add AGE backend")]
    (is (query/matches? i {}))
    (is (query/matches? i {:status :ready :tag "crypto" :text "age"}))
    (is (not (query/matches? i {:status :done})))
    (is (not (query/matches? i {:tag "web"})))
    (is (not (query/matches? i {:text "nope"})))
    (is (= [1] (map :id (query/filter-issues [i (issue 2 :ready :p1)] {:tag "crypto"}))))))

(deftest inbox-by-priority
  (is (= [2 1] (map :id (query/inbox [(issue 1 :inbox :p2) (issue 2 :inbox :p0)
                                      (issue 3 :ready :p0)])))))

(deftest epics
  (let [mk (fn [id status & [parts]]
             (cond-> {:id id :project "p" :title (str "t" id) :status status}
               parts (assoc :parts parts)))
        epic (mk 1 :in-progress #{5 4 3 2 9})
        issues [epic (mk 2 :done) (mk 3 :ready) (mk 4 :dropped) (mk 5 :done)
                (assoc (mk 6 :ready) :project "other" :parts #{2})]
        index (query/index-issues issues)]
    (testing "epic? needs a non-empty :parts"
      (is (query/epic? epic))
      (is (not (query/epic? (mk 2 :done))))
      (is (not (query/epic? (mk 2 :done #{})))))
    (testing "parts-of sorts by id and skips missing ids"
      (is (= [2 3 4 5] (map :id (query/parts-of epic index)))))
    (testing "epics-of stays inside the project"
      (is (= [1] (map :id (query/epics-of (mk 2 :done) issues))))
      (is (= [6] (map :id (query/epics-of (assoc (mk 2 :done) :project "other") issues)))))
    (testing "progress leaves dropped and missing parts out of the total"
      (is (= {:done 2 :total 3 :open 1 :dropped 1} (query/progress epic index))))
    (testing "progress of an empty epic"
      (is (= {:done 0 :total 0 :open 0 :dropped 0} (query/progress (mk 2 :done) index))))))

(deftest effective-tags-inherit-from-epics
  (let [epic (issue 1 :in-progress :p1 :tags #{"evals"} :parts #{2 3})
        child (issue 2 :ready :p1 :tags #{"cli"})
        other-project (issue 2 :ready :p1 :project "q")
        issues [epic child (issue 3 :ready :p1) other-project (issue 4 :ready :p1)]]
    (testing "own tags plus the tags of epics listing the issue"
      (is (= #{"cli" "evals"} (query/effective-tags child issues)))
      (is (= #{"evals"} (query/effective-tags (issue 3 :ready :p1) issues))))
    (testing "an issue of another project does not inherit"
      (is (= #{} (query/effective-tags other-project issues))))
    (testing "an absent or nil :parts is fine"
      (is (= #{} (query/effective-tags (issue 4 :ready :p1)
                                       [(assoc epic :parts nil) (issue 4 :ready :p1)]))))
    (testing "inheritance stops after one level"
      (let [top (issue 10 :ready :p1 :tags #{"stream"} :parts #{11})
            mid (issue 11 :ready :p1 :tags #{"mid"} :parts #{12})
            leaf (issue 12 :ready :p1)]
        (is (= #{"mid"} (query/effective-tags leaf [top mid leaf])))
        (is (= #{"mid" "stream"} (query/effective-tags mid [top mid leaf])))))))

(deftest with-effective-tags-annotates-and-feeds-tag-filter
  (let [issues (query/with-effective-tags [(issue 1 :ready :p1 :tags #{"evals"} :parts #{2})
                                           (issue 2 :ready :p1)])]
    (is (= #{"evals"} (:effective-tags (second issues))))
    (is (= [1 2] (map :id (query/filter-issues issues {:tag "evals"}))))
    (is (= [2] (map :id (query/filter-issues issues {:status :ready :tag "evals" :text "2"}))))))

(deftest group-by-tag-groups-sorts-and-leaves-untagged-last
  (let [issues [(issue 1 :ready :p2 :tags #{"obs" "cd"})
                (issue 2 :in-progress :p3 :tags #{"cd"})
                (issue 3 :ready :p0)
                (issue 4 :ready :p0 :tags #{"obs"})]
        groups (query/group-by-tag issues)]
    (testing "groups by tag name, untagged last"
      (is (= ["cd" "obs" nil] (map :tag groups))))
    (testing "an issue with several tags appears in each group"
      (is (= [1 2] (map :id (:issues (first groups)))))
      (is (= [4 1] (map :id (:issues (second groups))))))
    (testing "issues sort by lifecycle, priority, then id"
      (is (= [3] (map :id (:issues (last groups))))))
    (testing "counts per group"
      (is (= {:ready 1 :in-progress 1 :total 2}
             (select-keys (:counts (first groups)) [:ready :in-progress :total]))))
    (testing "no untagged group when everything is tagged"
      (is (= ["cd"] (map :tag (query/group-by-tag [(issue 2 :ready :p1 :tags #{"cd"})])))))
    (testing "empty input gives no groups"
      (is (= [] (query/group-by-tag []))))))

(deftest group-by-tag-uses-the-whole-scope-for-inheritance
  (let [epic (issue 1 :done :p1 :tags #{"evals"} :parts #{2})
        child (issue 2 :ready :p1)]
    (is (= ["evals"] (map :tag (query/group-by-tag [child] [epic child]))))
    (is (= [nil] (map :tag (query/group-by-tag [child]))))))

(deftest tag-counts-counts-open-issues
  (let [issues [(issue 1 :ready :p1 :tags #{"a"})
                (issue 2 :done :p1 :tags #{"a" "b"})
                (issue 3 :ready :p1)]]
    (is (= [{:tag "a" :open 1 :total 2} {:tag "b" :open 0 :total 1}]
           (query/tag-counts issues)))))
