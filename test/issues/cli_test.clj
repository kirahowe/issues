(ns issues.cli-test
  (:require [babashka.fs :as fs]
            [babashka.process :as process]
            [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [issues.cli :as cli]
            [issues.issue :as issue]
            [issues.render :as render]
            [issues.store :as store]
            [issues.test-util :as test-util]))

(defn- run
  "Run the CLI against the project at TMP, returning the result map."
  [tmp & args]
  (cli/run (into ["--dir" tmp "--edn"] args)))

(defn- issues-dir [tmp] (str (fs/path tmp ".issues")))
(defn- readme [tmp] (slurp (str (fs/path (issues-dir tmp) "README.md"))))

(deftest version
  (is (= "issues 0.2.0\n" (:data (cli/run ["version"]))))
  (is (= "issues 0.2.0\n" (:data (cli/run ["--version"])))))

(deftest help-and-unknown
  (is (= 0 (:exit (cli/run ["help"]))))
  (is (= 0 (:exit (cli/run []))))
  (is (= 0 (:exit (cli/run ["--help"]))))
  (let [{:keys [exit data]} (cli/run ["bogus"])]
    (is (= 1 exit))
    (is (re-find #"unknown command" data))))

(deftest format-flags
  (is (= :edn (:format (cli/run ["--edn" "help"]))))
  (is (= :json (:format (cli/run ["--json" "help"]))))
  (is (= :human (:format (cli/run ["help"])))))

(deftest outside-a-project
  (test-util/with-temp [tmp nil]
    (let [{:keys [exit data]} (run tmp "list")]
      (is (= 1 exit))
      (is (str/includes? data "issues init")))))

(deftest init-is-idempotent
  (test-util/with-temp [tmp nil]
    (let [first-run (run tmp "init" "--id" "fresh")]
      (is (= 0 (:exit first-run)))
      (is (str/starts-with? (:data first-run) "initialized"))
      (is (str/starts-with? (readme tmp) store/index-marker))
      (is (= "{:id \"fresh\"}\n" (slurp (str (fs/path (issues-dir tmp) "project.edn")))))
      (is (str/starts-with? (:data (run tmp "init")) "already")))))

(deftest add-files-an-inbox-request
  (test-util/with-temp [tmp "canonical"]
    (let [{:keys [exit data]} (run tmp "add" "New" "thing" "--type" "bug" "-p" "P1" "--tags" "a,b")
          file (str (fs/path (issues-dir tmp) "4-new-thing.edn"))]
      (is (= 0 exit))
      (is (= "canon#4" (:ref data)))
      (is (fs/exists? file))
      (is (not (fs/exists? (str (fs/path (issues-dir tmp) "4-new-thing.md")))))
      (let [on-disk (issue/parse-string (slurp file))]
        (is (= "New thing" (:title on-disk)))
        (is (= :inbox (:status on-disk)))
        (is (= :bug (:type on-disk)))
        (is (= :p1 (:priority on-disk)))
        (is (= #{"a" "b"} (:tags on-disk)))
        (is (= (issue/today) (:created on-disk))))
      (is (str/includes? (readme tmp) "New thing")))
    (testing "defaults and validation"
      (let [{:keys [data]} (run tmp "add" "Plain")]
        (is (= :feature (:type data)))
        (is (= :p2 (:priority data))))
      (is (= 1 (:exit (run tmp "add"))))
      (is (= 1 (:exit (run tmp "add" "x" "--type" "wat")))))
    (testing "a numeric value after the title stays text"
      (let [{:keys [exit data]} (run tmp "add" "x" "-p" "2")]
        (is (= 1 exit))
        (is (str/starts-with? data "--priority: must be one of")))
      (is (= #{"2026"} (:tags (:data (run tmp "add" "y" "--tags" "2026"))))))))

(deftest list-filters
  (test-util/with-temp [tmp "canonical"]
    (is (= [1 2] (map :id (:issues (:data (run tmp "list"))))))
    (is (= [1 2 3] (map :id (:issues (:data (run tmp "list" "--closed"))))))
    (is (= [3] (map :id (:issues (:data (run tmp "list" "--status" "done"))))))
    (is (= [2] (map :id (:issues (:data (run tmp "list" "--type" "bug"))))))
    (is (= [1] (map :id (:issues (:data (run tmp "list" "--tag" "alpha"))))))
    (is (= [2] (map :id (:issues (:data (run tmp "list" "-p" "p0"))))))
    (is (= 1 (:exit (run tmp "list" "--status" "wip"))))
    (is (false? (:all? (:data (run tmp "list")))))))

(deftest show-and-details
  (test-util/with-temp [tmp "canonical"]
    (let [{:keys [data]} (run tmp "show" "1")]
      (is (= "First issue" (:title data)))
      (is (= "canon#1" (:ref data)))
      (is (str/includes? (:details-text data) "Some prose.")))
    (is (nil? (:details-text (:data (run tmp "show" "2")))))
    (is (= 1 (:exit (run tmp "show" "42"))))
    (let [{:keys [exit data]} (run tmp "details" "2")
          md (str (fs/path (issues-dir tmp) "2-second-issue.md"))]
      (is (= 0 exit))
      (is (= md data))
      (is (str/starts-with? (slurp md) "# Second issue"))
      (is (= "2-second-issue.md" (:details (store/find-issue (issues-dir tmp) 2))))
      (is (str/includes? (readme tmp) "(2-second-issue.md)")))))

(defn- details-of [tmp n]
  (slurp (str (fs/path (issues-dir tmp) (:details (store/find-issue (issues-dir tmp) n))))))

(defn- add-with-stdin [tmp text & args]
  (binding [*in* (clojure.lang.LineNumberingPushbackReader. (java.io.StringReader. text))]
    (apply run tmp "add" args)))

(deftest add-files-details-from-a-body
  (test-util/with-temp [tmp nil]
    (let [body (str (fs/path tmp "body.md"))]
      (run tmp "init" "--id" "p")
      (spit body "## Plan\n\nDo it.\n\n## Acceptance criteria\n\n- [ ] Works\n")
      (let [{:keys [exit data]} (run tmp "add" "Filed in one go" "--body-file" body)]
        (is (= 0 exit))
        (is (= "1-filed-in-one-go.md" (:details data))))
      (is (= (str "# Filed in one go\n\n## Context\n\n## Acceptance criteria\n\n- [ ] Works\n\n"
                  "## Plan\n\nDo it.\n\n## Log\n")
             (details-of tmp 1)))
      (testing "stdin"
        (is (= 0 (:exit (add-with-stdin tmp "## Context\n\nWhy.\n"
                                        "From stdin" "--body-file" "-"))))
        (is (str/includes? (details-of tmp 2)
                           "# From stdin\n\n## Context\n\nWhy.\n\n## Acceptance criteria")))
      (testing "a bad body files nothing"
        (doseq [text ["## Plan\n\n## Plan\n" "# Title\n\n## Plan\n" "stray\n\n## Plan\n"]]
          (let [{:keys [exit data]} (add-with-stdin tmp text "Bad one" "--body-file" "-")]
            (is (= 1 exit))
            (is (str/includes? data "nothing was filed"))))
        (is (= 2 (count (store/read-all (issues-dir tmp)))))
        (is (not (fs/exists? (fs/path (issues-dir tmp) "3-bad-one.edn"))))
        (is (= 1 (:exit (run tmp "add" "Gone" "--body-file" (str (fs/path tmp "missing.md")))))))
      (testing "no flags: no details file"
        (is (nil? (:details (:data (run tmp "add" "Plain")))))))))

(deftest add-with-criteria-flags
  (test-util/with-temp [tmp nil]
    (run tmp "init" "--id" "p")
    (run tmp "add" "Quick" "--ac" "First" "--ac" "Second")
    (is (= (str "# Quick\n\n## Context\n\n## Acceptance criteria\n\n- [ ] First\n- [ ] Second\n\n"
                "## Plan\n\n## Log\n")
           (details-of tmp 1)))
    (is (= 1 (:exit (run tmp "add" "Blank" "--ac" " "))))
    (testing "together with a body"
      (add-with-stdin tmp "## Acceptance criteria\n\n- [ ] From body\n"
                      "Both" "--body-file" "-" "--ac" "Extra")
      (is (str/includes? (details-of tmp 2) "- [ ] From body\n- [ ] Extra\n\n## Plan")))))

(deftest details-prints-the-outline-apart-from-the-path
  (test-util/with-temp [tmp "canonical"]
    (let [{:keys [data notes]} (run tmp "details" "2")]
      (is (str/ends-with? data "2-second-issue.md"))
      (is (= ["sections: Context, Acceptance criteria, Plan, Log (edit these in place)"] notes)))))

(deftest set-validates-and-bumps-updated
  (test-util/with-temp [tmp "canonical"]
    (let [before (slurp (str (fs/path (issues-dir tmp) "1-first-issue.edn")))]
      (is (= 1 (:exit (run tmp "set" "1" "status" "wip"))))
      (is (= before (slurp (str (fs/path (issues-dir tmp) "1-first-issue.edn")))))
      (is (= 1 (:exit (run tmp "set" "1" "bogus" "x"))))
      (is (= 1 (:exit (run tmp "set" "1" "status"))))
      (is (= 1 (:exit (run tmp "set" "x" "status" "done")))))
    (let [{:keys [exit data]} (run tmp "set" "1" "status" "done")]
      (is (= 0 exit))
      (is (= :done (:status data)))
      (is (= (issue/today) (:updated (store/find-issue (issues-dir tmp) 1))))
      (is (str/includes? (readme tmp) "## Done\n\n| ID")))
    (is (= "Renamed" (:title (:data (run tmp "set" "1" "title" "Renamed")))))
    (is (fs/exists? (str (fs/path (issues-dir tmp) "1-first-issue.edn"))))
    (is (= #{"x"} (:tags (:data (run tmp "set" "1" "tags" "x")))))))

(deftest set-keeps-a-numeric-value-as-text
  (test-util/with-temp [tmp "canonical"]
    (is (= #{"2026"} (:tags (:data (run tmp "set" "1" "tags" "2026")))))
    (is (= #{2} (:blocked-by (:data (run tmp "set" "1" "blocked-by" "2")))))
    (testing "a bare id in related means this project"
      (is (= #{"canon#2"} (:related (:data (run tmp "set" "1" "related" "2")))))
      (is (= #{"canon#2" "other#3"}
             (:related (:data (run tmp "set" "1" "related" "2, other#3"))))))))

(deftest digit-only-option-values-stay-text
  (test-util/with-temp [tmp "canonical"]
    (is (str/includes? (:data (do (run tmp "changes" "2" "--note" "42")
                                  (run tmp "show" "2" "--edn")))
                       "changes requested: 42"))
    (is (str/includes? (:data (do (run tmp "approve" "1" "--note" "7")
                                  (run tmp "show" "1" "--edn")))
                       "approved: 7")))
  (test-util/with-temp [tmp nil]
    (run tmp "init" "--id" "2024")
    (is (= "{:id \"2024\"}\n" (slurp (str (fs/path (issues-dir tmp) "project.edn")))))))

(deftest status-sugar
  (test-util/with-temp [tmp "canonical"]
    (is (= :in-progress (:status (:data (run tmp "start" "1")))))
    (is (= :review (:status (:data (run tmp "review" "1" "--force")))))
    (is (= :done (:status (:data (run tmp "done" "1")))))
    (is (= :dropped (:status (:data (run tmp "drop" "1")))))))

(deftest review-needs-receipts
  (test-util/with-temp [tmp "canonical"]
    (let [details (str (fs/path (issues-dir tmp) "1-first-issue.md"))
          criteria! #(spit details (str "# First issue\n\n## Acceptance criteria\n\n" %
                                        "\n## Log\n"))]
      (testing "the template's empty checklist is not enough"
        (spit details (issue/details-template {:title "First issue"}))
        (let [{:keys [exit data]} (run tmp "review" "1")]
          (is (= 1 exit))
          (is (str/includes? data "canon#1 is not ready for review"))
          (is (str/includes? data "no acceptance criteria listed"))
          (is (str/includes? data "issues ac check 1 <n> --receipt"))))
      (testing "every gap is listed"
        (criteria! "- [ ] Parses input\n- [x] Prints output\n")
        (let [{:keys [exit data]} (run tmp "review" "1")]
          (is (= 1 exit))
          (is (str/includes? data "unchecked: Parses input"))
          (is (str/includes? data "no receipt: Prints output"))))
      (testing "set status review is gated the same way"
        (is (= 1 (:exit (run tmp "set" "1" "status" "review"))))
        (is (= :ready (:status (store/find-issue (issues-dir tmp) 1)))))
      (testing "an issue with no details at all"
        (is (str/includes? (:data (run tmp "review" "3")) "issues ac add 3")))
      (testing "a malformed file is fixed by hand, since ac won't touch it"
        (criteria! "- [x] A\n  - Receipt: ok\n\n## Acceptance criteria\n\n- [ ] B\n")
        (let [{:keys [data]} (run tmp "review" "1")]
          (is (str/includes? data (str "Fix that by hand in " details)))
          (is (not (str/includes? data "ac check")))))
      (testing "receipts on every criterion"
        (criteria! (str "- [x] Parses input\n  - Receipt: `bb test` passed\n"
                        "- [x] Prints output\n  - Receipt: commit abc123\n"))
        (is (= :review (:status (:data (run tmp "review" "1")))))
        (is (= :review (:status (:data (run tmp "set" "1" "status" "review")))))))))

(deftest errors-reach-stderr-from-a-real-process
  (test-util/with-temp [tmp "canonical"]
    (let [{:keys [exit out err]} (process/sh "bb" "--config" "bb.edn" "issues"
                                             "--dir" tmp "show" "99")]
      (is (= 1 exit))
      (is (= "" out))
      (is (str/includes? err "no issue 99 in canon")))))

(deftest block-and-unblock
  (test-util/with-temp [tmp "canonical"]
    (is (= 1 (:exit (run tmp "block" "1" "--on" "1"))))
    (is (= 1 (:exit (run tmp "block" "1" "--on" "99"))))
    (is (= 1 (:exit (run tmp "block" "1"))))
    (let [{:keys [data]} (run tmp "block" "1" "--on" "3")]
      (is (= #{3} (:blocked-by data)))
      (is (= :blocked (:status data))))
    (let [{:keys [data]} (run tmp "unblock" "1" "--on" "3")]
      (is (= #{} (:blocked-by data)))
      (is (= :ready (:status data))))
    (let [{:keys [data]} (run tmp "unblock" "2")]
      (is (= #{} (:blocked-by data)))
      (is (= :ready (:status data))))))

(deftest next-and-inbox
  (test-util/with-temp [tmp "canonical"]
    (is (= 1 (:id (:issue (:data (run tmp "next"))))))
    (run tmp "done" "1")
    (let [{:keys [exit data]} (run tmp "next")]
      (is (= 0 exit))
      (is (nil? (:issue data))))
    (is (= [] (:issues (:data (run tmp "inbox")))))
    (run tmp "add" "Fresh request")
    (is (= ["Fresh request"] (map :title (:issues (:data (run tmp "inbox"))))))))

(deftest index-states
  (test-util/with-temp [tmp "canonical"]
    (is (str/ends-with? (:data (run tmp "index")) "up to date"))
    (store/update! (issues-dir tmp) 3 #(assoc % :status :dropped))
    (is (str/ends-with? (:data (run tmp "index")) "written"))
    (spit (str (fs/path (issues-dir tmp) "README.md")) "# hand written\n")
    (is (= 1 (:exit (run tmp "index"))))
    (testing "mutations still succeed, with a warning, and leave the README alone"
      (let [{:keys [exit warnings]} (run tmp "start" "1")]
        (is (= 0 exit))
        (is (= 1 (count warnings)))
        (is (= "# hand written\n" (readme tmp)))))))

(deftest doctor-exit-codes
  (test-util/with-temp [tmp "canonical"]
    (is (= 0 (:exit (run tmp "doctor"))))
    (fs/copy (str (fs/path (issues-dir tmp) "3-third-issue.edn"))
             (str (fs/path (issues-dir tmp) "3-dup.edn")))
    (let [{:keys [exit data]} (run tmp "doctor")]
      (is (= 2 exit))
      (is (some #(= :duplicate-id (:kind %)) (:problems data)))
      (is (every? #(= "canon" (:project %)) (:problems data))))))

(deftest doctor-checks-details-structure
  (test-util/with-temp [tmp "canonical"]
    (let [details (str (fs/path (issues-dir tmp) "1-first-issue.md"))
          kinds (fn [] (into {} (comp (remove #(= :index-stale (:kind %)))
                                      (map (juxt :kind :severity)))
                             (:problems (:data (run tmp "doctor")))))]
      (testing "a duplicate section and a stray criterion are errors"
        (spit details (str (issue/details-template {:title "First issue"})
                           "\n## Acceptance criteria\n\n- [x] It works\n  - Receipt: ok\n"
                           "\n## Notes\n\n- [x] Also\n  - Receipt: ok\n"))
        (is (= 2 (:exit (run tmp "doctor"))))
        (is (= {:duplicate-section :error :criteria-outside-section :error} (kinds))))
      (testing "a ready or in-progress issue with no criteria is a warning"
        (spit details (issue/details-template {:title "First issue"}))
        (is (= {:no-criteria :warning} (kinds)))
        (is (= 0 (:exit (run tmp "doctor")))))
      (testing "an inbox issue with none is fine"
        (store/update! (issues-dir tmp) 1 #(assoc % :status :inbox))
        (is (= {} (kinds))))
      (testing "a closed issue's details are not checked"
        (spit details (str (issue/details-template {:title "First issue"})
                           "\n## Acceptance criteria\n"))
        (store/update! (issues-dir tmp) 1 #(assoc % :status :done))
        (is (= {} (kinds)))))))

(deftest ready-and-start-need-criteria
  (test-util/with-temp [tmp nil]
    (run tmp "init" "--id" "gate")
    (run tmp "add" "Bare")
    (testing "an inbox request needs none"
      (is (= :inbox (:status (store/find-issue (issues-dir tmp) 1)))))
    (testing "ready and start refuse an issue with no criteria"
      (doseq [args [["set" "1" "status" "ready"] ["start" "1"]]]
        (let [{:keys [exit data]} (apply run tmp args)]
          (is (= 1 exit))
          (is (str/includes? data "gate#1 has no acceptance criteria"))
          (is (str/includes? data "--force"))))
      (is (= :inbox (:status (store/find-issue (issues-dir tmp) 1)))))
    (testing "the template's empty checklist does not count"
      (run tmp "details" "1")
      (is (= 1 (:exit (run tmp "set" "1" "status" "ready")))))
    (testing "a duplicate section is named in the refusal"
      (let [details (str (fs/path (issues-dir tmp)
                                  (:details (store/find-issue (issues-dir tmp) 1))))]
        (spit details (str (slurp details) "\n## Acceptance criteria\n\n- [ ] A\n"))
        (is (str/includes? (:data (run tmp "start" "1"))
                           "2 ## Acceptance criteria sections"))))
    (testing "--force overrides"
      (is (= :ready (:status (:data (run tmp "set" "1" "status" "ready" "--force")))))
      (is (= :in-progress (:status (:data (run tmp "start" "1" "--force"))))))
    (testing "with a criterion listed, both go through"
      (run tmp "add" "Shaped")
      (test-util/add-criterion! (issues-dir tmp) 2)
      (is (= :ready (:status (:data (run tmp "set" "2" "status" "ready")))))
      (is (= :in-progress (:status (:data (run tmp "start" "2"))))))))

(deftest review-reports-a-second-criteria-section
  (test-util/with-temp [tmp "canonical"]
    (let [details (str (fs/path (issues-dir tmp) "1-first-issue.md"))]
      (spit details (str (slurp details)
                         "\n## Acceptance criteria\n\n- [x] It works\n  - Receipt: tested\n"))
      (let [{:keys [exit data]} (run tmp "review" "1")]
        (is (= 1 exit))
        (is (str/includes? data "2 ## Acceptance criteria sections; merge them into one"))
        (is (not (str/includes? data "no acceptance criteria listed")))))))

(deftest json-output-parses
  (test-util/with-temp [tmp "canonical"]
    (let [result (cli/run ["--dir" tmp "--json" "show" "2"])
          parsed (json/parse-string (render/emit result (:format result)))]
      (is (= "blocked" (get parsed "status")))
      (is (= [1] (get parsed "blocked-by"))))))

(deftest all-flag-spans-projects
  (test-util/with-temp [tmp "roots"]
    (let [cfg (str (fs/path tmp "config.edn"))
          _ (spit cfg (pr-str {:roots [tmp]}))
          all (fn [& args] (cli/run (into ["--config" cfg "--edn" "--all"] args)))]
      (is (= ["alpha#1" "alpha#2" "epsilon#1"]
             (sort (map :ref (:issues (:data (all "list" "--closed")))))))
      (is (true? (:all? (:data (all "list")))))
      (is (some? (:issue (:data (all "next")))))
      (is (= 0 (:exit (all "inbox"))))
      (let [{:keys [exit data]} (all "doctor")]
        (is (= 0 exit))
        (is (some #(= :shadowed-project (:kind %)) (:problems data))))
      (testing "--project selects one discovered project"
        (let [{:keys [data]} (cli/run ["--config" cfg "--edn" "--project" "alpha" "list"])]
          (is (= ["alpha#1" "alpha#2"] (sort (map :ref (:issues data))))))
        (is (= 1 (:exit (cli/run ["--config" cfg "--edn" "--project" "nope" "list"]))))))))

(deftest edn-output-round-trips
  (test-util/with-temp [tmp "canonical"]
    (let [result (run tmp "show" "1")]
      (is (map? (edn/read-string (render/emit result :edn)))))))

(deftest control-plane-commands
  (test-util/with-temp [tmp "roots"]
    (let [cfg (str (fs/path tmp "config.edn"))
          _ (spit cfg (pr-str {:roots [tmp]}))
          _ (fs/create-dirs (fs/path tmp "beta" ".jj"))
          cp (fn [& args] (cli/run (into ["--config" cfg "--edn"] args)))]
      (testing "projects"
        (let [{:keys [exit data]} (cp "projects")]
          (is (= 0 exit))
          (is (= ["alpha" "epsilon" "omega"] (map :id (:projects data))))
          (is (= 2 (:total (:counts (first (:projects data))))))
          (is (= ["beta"] (map :id (:candidates data))))
          (is (= 2 (count (:shadowed data))))
          (is (str/includes? (render/emit (assoc (cp "projects") :format :human) :human)
                             "candidates"))))
      (testing "status"
        (is (= ["alpha" "epsilon" "omega"] (map :project (:data (cp "status" "--all")))))
        (is (= [2] (map (comp :total :counts) (:data (cp "--project" "alpha" "status"))))))
      (testing "attention spans projects by default and narrows with --project"
        (let [{:keys [data]} (cp "attention")]
          (is (= #{:kira :claude :blocked} (set (keys data))))
          (is (= 3 (count (mapcat val data)))))
        (is (= 2 (count (mapcat val (:data (cp "--project" "alpha" "attention")))))))
      (testing "snapshot"
        (let [{:keys [data] :as result} (cp "snapshot")]
          (is (= #{:scanned-at :roots :projects :candidates :shadowed :warnings}
                 (set (keys data))))
          (is (not-any? #(contains? % :details-text) (mapcat :issues (:projects data))))
          (is (str/starts-with? (render/emit result :human) "{")))
        (is (every? #(contains? % :details-text)
                    (mapcat :issues (:projects (:data (cp "snapshot" "--with-details")))))))
      (testing "config"
        (let [{:keys [data]} (cp "config")]
          (is (= cfg (:path data)))
          (is (true? (:exists? data)))
          (is (= [tmp] (:roots (:config data)))))
        (let [{:keys [data]} (cli/run ["--config" (str (fs/path tmp "nope.edn")) "--edn" "config"])]
          (is (false? (:exists? data))))))))

(deftest status-in-project-scope
  (test-util/with-temp [tmp "canonical"]
    (let [{:keys [data]} (run tmp "status")]
      (is (= [{:project "canon" :total 3 :ready 1 :blocked 1 :done 1}]
             (map #(select-keys (merge (:counts %) {:project (:project %)})
                                [:project :total :ready :blocked :done])
                  data))))))

(deftest ui-scope
  (test-util/with-temp [tmp "roots"]
    (let [cfg-file (str (fs/path tmp "config.edn"))
          _ (spit cfg-file (pr-str {:roots [(str (fs/path tmp "epsilon"))]}))
          alpha (str (fs/path tmp "alpha"))
          load-ids (fn [opts] (mapv :id ((#'cli/ui-loader (assoc opts :config cfg-file)))))]
      (testing "default: every project at or below --dir"
        (is (= ["alpha" "epsilon" "omega"] (load-ids {:dir tmp}))))
      (testing "inside a project: that project's root is the tree root"
        (fs/create-dirs (str (fs/path alpha "src")))
        (is (= ["alpha"] (load-ids {:dir (str (fs/path alpha "src"))}))))
      (testing "nested projects are included unless --local"
        (fs/create-dirs (str (fs/path alpha "inner" ".issues")))
        (is (= ["alpha" "inner"] (load-ids {:dir alpha})))
        (is (= ["alpha"] (load-ids {:dir alpha :local true}))))
      (testing "--project and --all resolve through the configured roots"
        (is (= ["epsilon"] (load-ids {:dir tmp :project "epsilon"})))
        (is (= ["epsilon"] (load-ids {:dir tmp :all true}))))
      (testing "a tree with no projects fails up front"
        (let [plain (str (fs/path tmp "plain"))
              ex (try (#'cli/ui-loader {:dir plain :config cfg-file})
                      (catch clojure.lang.ExceptionInfo e e))]
          (is (= 1 (:issues/exit (ex-data ex))))
          (is (str/includes? (ex-message ex) plain)))))))

(deftest verdicts-from-the-command-line
  (test-util/with-temp [tmp "canonical"]
    (testing "approve closes the issue and logs the note"
      (let [{:keys [exit data]} (run tmp "approve" "1" "--note" "looks right")]
        (is (= 0 exit))
        (is (= :done (:status data)))
        (is (= "canon#1" (:ref data)))
        (is (str/includes? (:data (run tmp "show" "1" "--edn")) "approved: looks right"))))
    (testing "changes needs a note and goes back to ready"
      (is (= 1 (:exit (run tmp "changes" "2"))))
      (is (= :ready (:status (:data (run tmp "changes" "2" "--note" "cover the edge"))))))
    (testing "reject drops without a note"
      (is (= :dropped (:status (:data (run tmp "reject" "3"))))))
    (testing "an unknown issue fails"
      (is (= 1 (:exit (run tmp "approve" "99")))))))

(defn- epic-project!
  "A fresh project at TMP with epic 1 over parts 2, 3 and 4."
  [tmp]
  (run tmp "init" "--id" "ep")
  (doseq [t ["Epic" "One" "Two" "Three" "Loose"]] (run tmp "add" t))
  (run tmp "set" "1" "parts" "2,3,4"))

(deftest epic-show-and-list
  (test-util/with-temp [tmp nil]
    (epic-project! tmp)
    (test-util/add-criterion! (issues-dir tmp) 2)
    (run tmp "start" "2")
    (run tmp "done" "3")
    (run tmp "drop" "4")
    (testing "show lists parts with live status and progress"
      (let [{:keys [data]} (run tmp "show" "1")]
        (is (= [[2 :in-progress] [3 :done] [4 :dropped]]
               (map (juxt :id :status) (:parts-detail data))))
        (is (= {:done 1 :total 2 :open 1 :dropped 1} (:progress data)))
        (is (= [] (:epics data))))
      (is (str/includes? (render/emit (run tmp "show" "1") :human) "1/2 done")))
    (testing "a part shows its epic; an ordinary issue shows neither"
      (is (= [1] (map :id (:epics (:data (run tmp "show" "2"))))))
      (is (str/includes? (render/emit (run tmp "show" "2") :human) "part of"))
      (is (not (contains? (:data (run tmp "show" "5")) :progress))))
    (testing "list --epic shows the open parts, composing with other filters"
      (is (= [2] (map :id (:issues (:data (run tmp "list" "--epic" "1"))))))
      (is (= [2 3 4] (map :id (:issues (:data (run tmp "list" "--epic" "1" "--closed"))))))
      (is (= [3] (map :id (:issues (:data (run tmp "list" "--epic" "1" "--status" "done"))))))
      (is (= 1 (:exit (run tmp "list" "--epic" "42")))))))

(deftest epic-review-needs-finished-parts
  (test-util/with-temp [tmp nil]
    (epic-project! tmp)
    (let [{:keys [exit data]} (run tmp "review" "1")]
      (is (= 1 exit))
      (is (str/includes? data "Parts still open"))
      (is (str/includes? data "#2 inbox  One")))
    (is (= 1 (:exit (run tmp "set" "1" "status" "review"))))
    (is (= :review (:status (:data (run tmp "review" "1" "--force")))))
    (doseq [n ["2" "3" "4"]] (run tmp "done" n))
    (test-util/add-criterion! (issues-dir tmp) 1)
    (run tmp "set" "1" "status" "in-progress")
    (let [details (str (fs/path (issues-dir tmp) "1-epic.md"))]
      (run tmp "details" "1")
      (spit details "# Epic\n\n## Acceptance criteria\n\n- [x] Done\n  - Receipt: ok\n"))
    (is (= :review (:status (:data (run tmp "review" "1")))))))

(deftest epic-doctor-and-renumber
  (test-util/with-temp [tmp nil]
    (epic-project! tmp)
    (run tmp "set" "1" "parts" "2,3,4,99")
    (run tmp "set" "2" "parts" "1,1")
    (let [kinds (set (map :kind (:problems (:data (run tmp "doctor")))))]
      (is (contains? kinds :dangling-part))
      (is (contains? kinds :part-cycle)))
    (run tmp "set" "1" "parts" "2,3,4")
    (run tmp "set" "2" "parts" "")
    (testing "renumber rewrites :parts, and adds none to issues without it"
      (let [{:keys [data]} (run tmp "renumber" "3" "--to" "9")]
        (is (= [1] (:rewritten data))))
      (is (= #{2 9 4} (:parts (store/find-issue (issues-dir tmp) 1))))
      (is (not (contains? (store/find-issue (issues-dir tmp) 5) :parts))))))

(defn- streams-project
  "Write issues into TMP's `.issues/` by hand (`:parts` is not set through
  the CLI): an epic (#1, tagged evals, parts #{2 3}), a part tagged cli
  (#2), a part with no tags of its own (#3), a done issue tagged cd (#4)
  and an untagged one (#5)."
  [tmp]
  (doseq [[id title status tags parts]
          [[1 "Evals" :in-progress #{"evals"} #{2 3}]
           [2 "Runner" :ready #{"cli"} #{}]
           [3 "Scorer" :ready #{} #{}]
           [4 "Pipeline" :done #{"cd"} #{}]
           [5 "Loose" :ready #{} #{}]]]
    (spit (str (fs/path (issues-dir tmp) (str id "-issue.edn")))
          (pr-str {:id id :title title :status status :type :feature :priority :p2
                   :created "2026-11-01" :updated "2026-11-01" :tags tags
                   :blocked-by #{} :related #{} :parts parts}))))

(deftest list-by-tag
  (test-util/with-temp [tmp nil]
    (run tmp "init" "--id" "s")
    (streams-project tmp)
    (let [groups (fn [& args] (:groups (:data (apply run tmp "list" "--by-tag" args))))
          ids (fn [g] (map :id (:issues g)))]
      (testing "an epic's tag reaches its parts, and untagged comes last"
        (is (= ["cli" "evals" nil] (map :tag (groups))))
        (is (= [2 3 1] (ids (second (groups)))))
        (is (= [5] (ids (last (groups))))))
      (testing "filters apply, and a filtered-out epic still lends its tag"
        (let [gs (groups "--status" "ready" "--tag" "evals")]
          (is (= ["evals"] (map :tag gs)))
          (is (= [2 3] (ids (first gs)))))
        (is (= ["cd"] (map :tag (groups "--status" "done")))))
      (testing "--closed includes the closed issues"
        (is (= ["cd" "cli" "evals" nil] (map :tag (groups "--closed")))))
      (testing "human output has a heading per group"
        (let [out (render/emit (cli/run ["--dir" tmp "list" "--by-tag"]) :human)]
          (is (str/includes? out "evals  (3 open, 3 total)"))
          (is (str/includes? out "(untagged)")))))))

(deftest list-tag-matches-inherited-tags
  (test-util/with-temp [tmp nil]
    (run tmp "init" "--id" "s")
    (streams-project tmp)
    (is (= [2 3 1] (map :id (:issues (:data (run tmp "list" "--tag" "evals"))))))))

(deftest tags-command
  (test-util/with-temp [tmp nil]
    (run tmp "init" "--id" "s")
    (streams-project tmp)
    (is (= [{:tag "cli" :open 1 :total 1} {:tag "evals" :open 3 :total 3}]
           (:tags (:data (run tmp "tags")))))
    (is (= ["cd" "cli" "evals"] (map :tag (:tags (:data (run tmp "tags" "--closed"))))))
    (is (str/includes? (render/emit (cli/run ["--dir" tmp "tags"]) :human) "evals"))))

(defn- details-file [tmp n]
  (str (fs/path (issues-dir tmp) (:details (store/find-issue (issues-dir tmp) n)))))

(deftest ac-lists-criteria
  (test-util/with-temp [tmp "canonical"]
    (spit (details-file tmp 1)
          (str "# First issue\n\n## Acceptance criteria\n\n- [x] Parses input\n"
               "  - Receipt: `bb test` passed\n- [ ] Prints output\n"))
    (is (= {:ref "canon#1"
            :criteria [{:n 1 :text "Parses input" :checked true :receipts ["`bb test` passed"]}
                       {:n 2 :text "Prints output" :checked false :receipts []}]}
           (:data (run tmp "ac" "1"))))
    (let [out (render/emit (cli/run ["--dir" tmp "--json" "ac" "1"]) :json)]
      (is (= 2 (count (get (json/parse-string out) "criteria")))))
    (let [text (render/emit (cli/run ["--dir" tmp "ac" "1"]) :human)]
      (is (str/includes? text "  1. [x] Parses input\n       Receipt: `bb test` passed\n"))
      (is (str/includes? text "  2. [ ] Prints output\n")))))

(deftest ac-add-appends-and-creates-details
  (test-util/with-temp [tmp "canonical"]
    (testing "an issue with no details file gets one, without the stub"
      (is (nil? (:details (store/find-issue (issues-dir tmp) 2))))
      (let [{:keys [exit data]} (run tmp "ac" "add" "2" "Does the thing")]
        (is (= 0 exit))
        (is (= ["Does the thing"] (map :text (:criteria data)))))
      (is (str/includes? (slurp (details-file tmp 2))
                         "## Acceptance criteria\n\n- [ ] Does the thing\n\n## Plan")))
    (testing "later criteria follow the last one"
      (run tmp "ac" "add" "2" "Does another")
      (is (= ["Does the thing" "Does another"]
             (map :text (:criteria (:data (run tmp "ac" "2")))))))
    (testing "unquoted words make one criterion"
      (run tmp "ac" "add" "2" "Handles" "many" "words")
      (is (= "Handles many words" (:text (peek (:criteria (:data (run tmp "ac" "2"))))))))
    (testing "text is required"
      (is (= 1 (:exit (run tmp "ac" "add" "2" "  ")))))))

(deftest ac-check-and-uncheck
  (test-util/with-temp [tmp "canonical"]
    (let [details (details-file tmp 1)]
      (spit details (str "# First issue\n\n## Acceptance criteria\n\n- [ ] Parses input\n"
                         "- [ ] Prints output\n\n## Log\n"))
      (testing "a receipt is required"
        (is (= 1 (:exit (run tmp "ac" "check" "1" "1"))))
        (is (str/includes? (slurp details) "- [ ] Parses input")))
      (testing "two receipts, and review then passes"
        (is (= 0 (:exit (run tmp "ac" "check" "1" "1" "--receipt" "`bb test` passed"
                             "--receipt" "src/a.clj:10"))))
        (is (= 0 (:exit (run tmp "ac" "check" "1" "2" "--receipt" "ran it"))))
        (is (= (str "# First issue\n\n## Acceptance criteria\n\n- [x] Parses input\n"
                    "  - Receipt: `bb test` passed\n  - Receipt: src/a.clj:10\n"
                    "- [x] Prints output\n  - Receipt: ran it\n\n## Log\n")
               (slurp details)))
        (is (= :review (:status (:data (run tmp "review" "1"))))))
      (testing "checking a checked item adds receipts"
        (run tmp "ac" "check" "1" "2" "--receipt" "and again")
        (is (= ["ran it" "and again"] (:receipts (second (:criteria (:data (run tmp "ac" "1"))))))))
      (testing "uncheck keeps the receipts and review then refuses"
        (let [{:keys [data]} (run tmp "ac" "uncheck" "1" "2")]
          (is (= {:n 2 :text "Prints output" :checked false :receipts ["ran it" "and again"]}
                 (second (:criteria data)))))
        (is (= 1 (:exit (run tmp "review" "1")))))
      (testing "out of range"
        (doseq [n ["0" "3"]]
          (let [before (slurp details)
                {:keys [exit data]} (run tmp "ac" "check" "1" n "--receipt" "x")]
            (is (= 1 exit))
            (is (str/includes? data "has 2 criteria"))
            (is (= before (slurp details))))))
      (testing "no criteria section"
        (spit details "# First issue\n\n## Log\n")
        (let [{:keys [exit data]} (run tmp "ac" "uncheck" "1" "1")]
          (is (= 1 exit))
          (is (str/includes? data "issues ac add 1"))))
      (testing "no details file"
        (let [{:keys [exit data]} (run tmp "ac" "check" "2" "1" "--receipt" "x")]
          (is (= 1 exit))
          (is (str/includes? data "issues ac add 2")))))))

(deftest ac-refuses-a-malformed-details-file
  (test-util/with-temp [tmp "canonical"]
    (let [details (details-file tmp 1)
          text (str "# First issue\n\n## Acceptance criteria\n\n- [ ] A\n\n"
                    "## Acceptance criteria\n\n- [ ] B\n")]
      (spit details text)
      (doseq [args [["ac" "add" "1" "C"]
                    ["ac" "check" "1" "1" "--receipt" "x"]
                    ["ac" "uncheck" "1" "1"]]]
        (let [{:keys [exit data]} (apply run tmp args)]
          (is (= 1 exit))
          (is (str/includes? data "2 ## Acceptance criteria sections"))
          (is (= text (slurp details))))))))
