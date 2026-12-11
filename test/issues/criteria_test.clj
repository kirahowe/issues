(ns issues.criteria-test
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [issues.criteria :as criteria]
            [issues.issue :as issue]))

(def details
  (str "# T\n\n## Context\n\n- [x] not a criterion\n\n"
       "## Acceptance criteria\n\n"
       "- [x] Lists every issue in review across the\n"
       "      configured roots\n"
       "  - Receipt: `bb test issues.tui-test` passed,\n"
       "    6 tests\n"
       "  - receipt: driven through a pty\n"
       "- [X] Logs the note\n"
       "  - Receipt:   \n"
       "- [ ] Opens the editor\n"
       "\n### Stretch\n\n- [ ] Multi-line notes\n"
       "\n## Plan\n\n- [ ] not a criterion either\n"))

(deftest parse
  (is (= [{:text "Lists every issue in review across the configured roots" :checked? true
           :receipts ["`bb test issues.tui-test` passed, 6 tests" "driven through a pty"]}
          {:text "Logs the note" :checked? true :receipts []}
          {:text "Opens the editor" :checked? false :receipts []}
          {:text "Multi-line notes" :checked? false :receipts []}]
         (criteria/parse details)))
  (testing "the details template's empty item is skipped"
    (is (= [] (criteria/parse (issue/details-template {:title "T"})))))
  (testing "no section"
    (is (nil? (criteria/parse "# T\n\nprose\n")))
    (is (nil? (criteria/parse nil))))
  (testing "a heading on the last line"
    (is (= [] (criteria/parse "# T\n\n## Acceptance criteria")))))

(deftest summary
  (is (= {:total 4 :checked 2 :receipted 1} (criteria/summary (criteria/parse details))))
  (is (= {:total 0 :checked 0 :receipted 0} (criteria/summary nil))))

(deftest structure
  (let [template (issue/details-template {:title "T"})]
    (testing "the template and a file missing sections are sound"
      (is (= [] (criteria/structure template)))
      (is (= [] (criteria/structure "# T\n\n## Context\n\n## Acceptance criteria\n\n- [ ] A\n")))
      (is (= [] (criteria/structure nil))))
    (testing "a second criteria section is a duplicate"
      (is (= [{:kind :duplicate-section :severity :error
               :msg "2 ## Acceptance criteria sections; merge them into one"}]
             (criteria/structure
              (str template "\n## Acceptance criteria\n\n- [x] It works\n  - Receipt: ok\n")))))
    (testing "any of the four sections can be duplicated"
      (is (= [:duplicate-section]
             (map :kind (criteria/structure (str template "\n## log\n"))))))
    (testing "a receipted item outside the criteria section is stray"
      (let [problems (criteria/structure
                      (str template "\n## Notes\n\n- [x] Sneaky\n  - Receipt: ok\n"))]
        (is (= [:criteria-outside-section] (map :kind problems)))
        (is (= :error (:severity (first problems))))
        (is (str/includes? (:msg (first problems)) "Sneaky"))))
    (testing "plain checklist steps in Plan are not flagged"
      (is (= [] (criteria/structure (str "# T\n\n## Acceptance criteria\n\n- [ ] A\n"
                                         "\n## Plan\n\n- [ ] Step one\n- [x] Step two\n")))))
    (testing "sections out of template order warn"
      (is (= [[:section-order :warning]]
             (map (juxt :kind :severity)
                  (criteria/structure "## Plan\n\n## Acceptance criteria\n\n- [ ] A\n")))))))

(deftest gaps
  (is (= ["unchecked: Opens the editor" "unchecked: Multi-line notes"
          "no receipt: Logs the note"]
         (criteria/gaps details)))
  (is (= ["no details file with acceptance criteria"] (criteria/gaps nil)))
  (is (= ["no ## Acceptance criteria section"] (criteria/gaps "# T\n")))
  (is (= ["no acceptance criteria listed"] (criteria/gaps (issue/details-template {:title "T"}))))
  (is (= [] (criteria/gaps "## Acceptance criteria\n\n- [x] Done\n  - Receipt: ok\n")))
  (testing "a second criteria section is reported, not hidden"
    (is (= ["2 ## Acceptance criteria sections; merge them into one"]
           (criteria/gaps (str (issue/details-template {:title "T"})
                               "\n## Acceptance criteria\n\n- [x] Done\n  - Receipt: ok\n")))))
  (testing "a stray receipted item is reported"
    (is (= ["criterion outside ## Acceptance criteria: Done"]
           (criteria/gaps (str "## Acceptance criteria\n\n- [x] A\n  - Receipt: ok\n"
                               "\n## Log\n\n- [x] Done\n  - Receipt: ok\n"))))))

(deftest listed?
  (is (true? (criteria/listed? "## Acceptance criteria\n\n- [ ] A\n")))
  (is (false? (criteria/listed? (issue/details-template {:title "T"}))))
  (is (false? (criteria/listed? nil))))

(deftest compose-details
  (testing "nothing given is the template"
    (is (= {:text (issue/details-template {:title "T"})} (criteria/compose-details "T" nil nil))))
  (testing "the stub is replaced by criteria"
    (is (re-find #"## Acceptance criteria\n\n- \[ \] A\n\n## Plan"
                 (:text (criteria/compose-details "T" nil ["A"])))))
  (testing "sections come back in template order, extras last"
    (is (= ["Context" "Acceptance criteria" "Plan" "Log" "Notes"]
           (criteria/headings
            (:text (criteria/compose-details "T" "## Notes\n\nx\n\n## plan\n\ny\n" nil))))))
  (testing "problems"
    (is (= 1 (count (:errors (criteria/compose-details "T" "## Log\n\n## Log\n" nil)))))
    (is (:errors (criteria/compose-details "T" "# T\n" nil)))
    (is (:text (criteria/compose-details "T" "## Plan\n\n```sh\n# comment\n```\n" nil)))))
