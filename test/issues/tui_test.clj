(ns issues.tui-test
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [issues.tui :as tui]))

(def issues
  [{:ref "a#1" :id 1 :project "a" :title "One" :status :review :type :feature
    :priority :p1 :updated "2026-10-01" :details-text "## Log\n\n- did it"}
   {:ref "b#4" :id 4 :project "b" :title "Four" :status :review :type :bug
    :priority :p2 :updated "2026-10-02"}])

(defn- keys->
  "Feed KEYS through `step` from STATE, returning the last [state effect]."
  [state & keys]
  (reduce (fn [[s _] k] (tui/step s k)) [state nil] keys))

(def start (tui/init-state issues))

(deftest navigation
  (is (= 1 (:sel (first (keys-> start "j")))))
  (is (= 1 (:sel (first (keys-> start :down :down :down)))))
  (is (= 0 (:sel (first (keys-> start "j" "k")))))
  (is (= :detail (:view (first (keys-> start :enter)))))
  (is (= :list (:view (first (keys-> start :enter :esc)))))
  (is (= 1 (:sel (first (keys-> start :enter "n")))))
  (is (= [:quit] (second (keys-> start "q"))))
  (is (= [:quit] (second (keys-> start :ctrl-c))))
  (is (= [:reload] (second (keys-> start "R"))))
  (is (= [:edit (first issues)] (second (keys-> start "e"))))
  (testing "escape in the detail view goes back rather than quitting"
    (is (nil? (second (keys-> start :enter :esc))))))

(deftest verdict-prompts
  (testing "approve with no note"
    (is (= [:verdict (first issues) :approve ""] (second (keys-> start "a" :enter)))))
  (testing "typing, backspace, and keys that are commands elsewhere"
    (is (= [:verdict (second issues) :reject "no q"]
           (second (keys-> start "j" "r" "n" "o" " " "q" "x" :backspace :enter)))))
  (testing "request changes refuses an empty note"
    (let [[s effect] (keys-> start "c" " " :enter)]
      (is (nil? effect))
      (is (:prompt s))
      (is (re-find #"note is required" (:flash s)))))
  (testing "escape cancels"
    (let [[s effect] (keys-> start "c" "x" :esc)]
      (is (nil? effect))
      (is (nil? (:prompt s)))))
  (testing "nothing to judge in an empty inbox"
    (is (nil? (:prompt (first (keys-> (tui/init-state []) "a")))))))

(deftest refreshing-the-list
  (let [reading (first (keys-> start :enter))]
    (testing "the cursor follows the same issue"
      (let [s (tui/with-issues (first (keys-> start "j")) (reverse issues))]
        (is (= 0 (:sel s)))
        (is (= "b#4" (:ref (tui/selected s))))))
    (testing "a reviewed issue gone from the detail view moves on to the next"
      (let [s (tui/with-issues reading (rest issues))]
        (is (= :detail (:view s)))
        (is (= "b#4" (:ref (tui/selected s))))))
    (testing "an emptied inbox returns to the list"
      (is (= :list (:view (tui/with-issues reading [])))))))

(deftest rendering
  (let [plain #(str/replace % #"\u001b\[[0-9;?]*[A-Za-z]" "")]
    (testing "every frame fills the screen exactly"
      (doseq [s [start (first (keys-> start :enter)) (first (keys-> start "c" "h" "i"))
                 (tui/init-state [])]]
        (is (= 12 (count (tui/render s 12 60))))))
    (testing "list"
      (let [lines (map plain (tui/render start 12 60))]
        (is (str/includes? (first lines) "2 awaiting review"))
        (is (some #(str/includes? % "a#1  P1  feature  -      2026-10-01  One") lines))
        (is (every? #(<= (count %) 60) lines))))
    (testing "detail"
      (let [lines (map plain (tui/render (first (keys-> start :enter)) 20 60))]
        (is (str/includes? (first lines) "a#1  ·  1 of 2"))
        (is (some #(str/includes? % "- did it") lines))))
    (testing "prompt"
      (let [lines (map plain (tui/render (first (keys-> start "c" "h" "i")) 12 60))]
        (is (some #(str/includes? % "Changes for a#1: hi") lines))))
    (testing "empty"
      (is (some #(str/includes? % "Nothing awaiting review")
                (map plain (tui/render (tui/init-state []) 12 60)))))))

(deftest criteria-cell
  (let [cell #(tui/criteria-cell {:details-text (str "## Acceptance criteria\n\n" %)})]
    (is (= "-" (tui/criteria-cell {})))
    (is (= "1/1" (cell "- [x] a\n  - Receipt: ok\n")))
    (is (= "1/2!" (cell "- [x] a\n  - Receipt: ok\n- [x] b\n")))
    (is (= "0/1!" (cell "- [ ] a\n")))))

(deftest wrap
  (is (= ["aaa bbb" "ccc"] (tui/wrap "aaa bbb ccc" 10)))
  (is (= ["" "x"] (tui/wrap "\nx" 10))))

(def tagged
  (let [mk (fn [id project tags & {:as more}]
             (merge {:ref (str project "#" id) :id id :project project :title (str "T" id)
                     :status :review :type :feature :priority :p2 :updated "2026-10-01"
                     :tags tags}
                    more))]
    [(mk 1 "a" #{"obs" "cd"} :priority :p1)
     (mk 2 "a" #{})
     (mk 3 "a" #{"obs"})
     (mk 5 "a" #{})
     (mk 4 "a" #{} :status :in-progress :tags #{"evals"} :parts #{2})]))

(deftest grouped-reviews-flatten-under-the-first-group
  (let [reviews (filter #(= :review (:status %)) tagged)
        flat (tui/grouped-reviews reviews tagged)]
    (testing "groups by tag name, untagged last, an issue once under its first group"
      (is (= [["a#1" "cd"] ["a#2" "evals"] ["a#3" "obs"] ["a#5" nil]] (map (juxt :ref :group) flat))))
    (testing "an epic that is not itself in review still lends its tag"
      (is (= "evals" (:group (second flat)))))
    (testing "without tags there are no groups to speak of"
      (is (= [nil nil] (map :group (tui/grouped-reviews (take 2 issues) issues)))))))

(deftest grouped-navigation-and-verdicts
  (let [flat (tui/grouped-reviews (filter #(= :review (:status %)) tagged) tagged)
        s (tui/init-state flat)]
    (testing "j and k walk the issues in display order; headings are never selected"
      (is (= ["a#1" "a#2" "a#3" "a#5"]
             (map #(:ref (tui/selected (first (apply keys-> s (repeat % "j"))))) [0 1 2 3])))
      (is (= "a#2" (:ref (tui/selected (first (keys-> s "j" "j" "k")))))))
    (testing "a verdict acts on the issue under the cursor"
      (is (= [:verdict (second flat) :approve ""] (second (keys-> s "j" "a" :enter)))))))

(deftest grouped-rendering
  (let [plain #(str/replace % #"\u001b\[[0-9;?]*[A-Za-z]" "")
        flat (tui/grouped-reviews (filter #(= :review (:status %)) tagged) tagged)
        s (tui/init-state flat)
        lines (map plain (tui/render s 14 60))]
    (is (= 14 (count lines)))
    (testing "a heading row precedes each group"
      (is (= ["cd" "evals" "obs" "(untagged)"]
             (keep #(second (re-matches #" ([a-z(][a-z()]*)\s*" %)) lines))))
    (testing "the cursor row is the selected issue, however many headings come before it"
      (let [at-end (map plain (tui/render (first (keys-> s "j" "j" "j")) 6 60))]
        (is (some #(str/includes? % "a#5") at-end))
        (is (= 6 (count at-end)))))))

(deftest no-headings-when-nothing-is-tagged
  (let [flat (tui/grouped-reviews issues issues)
        lines (map #(str/replace % #"\u001b\[[0-9;?]*[A-Za-z]" "") (tui/render (tui/init-state flat) 12 60))]
    (is (not-any? #(str/includes? % "(untagged)") lines))))
