(ns issues.ui-test
  (:require [babashka.fs :as fs]
            [babashka.http-client :as http]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [issues.project :as project]
            [issues.store :as store]
            [issues.test-util :as test-util]
            [issues.ui :as ui]))

(defn- loader
  [& issues-dirs]
  (fn [] (mapv #(project/read-project {:issues-dir %}) issues-dirs)))

(defn- get-page
  [handler uri & [query-string]]
  (handler {:request-method :get :uri uri :query-string query-string}))

(deftest board-and-issue-pages
  (test-util/with-temp [tmp "canonical"]
    (let [dir (str (fs/path tmp ".issues"))
          _ (store/create! dir {:title "Escaped <b>title</b>"} "2026-09-01")
          handler (ui/handler (loader dir))]
      (testing "board"
        (let [{:keys [status headers body]} (get-page handler "/")]
          (is (= 200 status))
          (is (str/starts-with? (get headers "Content-Type") "text/html"))
          (is (str/includes? body "canon issues"))
          (is (str/includes? body "First issue"))
          (is (str/includes? body "blocked by 1"))
          (is (str/includes? body "Third issue"))
          (is (str/includes? body "Escaped &lt;b&gt;title&lt;/b&gt;"))
          (is (not (str/includes? body "<b>title</b>")))
          (is (not (str/includes? body "nav class=\"projects\"")))))
      (testing "issue with details"
        (let [{:keys [status body]} (get-page handler "/i/canon/1")]
          (is (= 200 status))
          (is (str/includes? body "Some prose."))
          (is (str/includes? body "<h1>First issue</h1>"))))
      (testing "issue without details"
        (let [{:keys [status body]} (get-page handler "/i/canon/2")]
          (is (= 200 status))
          (is (str/includes? body "issues details 2"))
          (is (str/includes? body "href=\"/i/canon/1\""))))
      (testing "404s"
        (is (= 404 (:status (get-page handler "/i/canon/42"))))
        (is (= 404 (:status (get-page handler "/i/other/1"))))
        (is (= 404 (:status (get-page handler "/nope"))))))))

(deftest multi-project-board-filters
  (test-util/with-temp [tmp "roots"]
    (let [handler (ui/handler (loader (str (fs/path tmp "alpha" ".issues"))
                                      (str (fs/path tmp "epsilon" ".issues"))))
          all (:body (get-page handler "/"))
          only (:body (get-page handler "/" "project=epsilon"))]
      (is (str/includes? all "alpha#1"))
      (is (str/includes? all "epsilon#1"))
      (is (str/includes? all "nav class=\"projects\""))
      (is (str/includes? only "epsilon#1"))
      (is (not (str/includes? only "alpha#1")))
      (testing "the group toggle and project links keep each other's params"
        (let [grouped (:body (get-page handler "/" "project=epsilon&group=tag"))]
          (is (str/includes? grouped "href=\"/?project=epsilon\""))
          (is (str/includes? grouped "href=\"/?project=alpha&amp;group=tag\""))
          (is (str/includes? grouped "class=\"lane\"")))))))

(deftest http-round-trip
  (test-util/with-temp [tmp "canonical"]
    (let [{:keys [port url stop]} (ui/start! {:load (loader (str (fs/path tmp ".issues")))
                                              :port 0})]
      (try
        (is (pos? port))
        (is (str/starts-with? url "http://127.0.0.1:"))
        (is (str/includes? (:body (http/get url)) "First issue"))
        (is (= 404 (:status (http/get (str url "nope") {:throw false}))))
        (finally
          (stop))))))

(deftest board-grouped-by-tag
  (let [mk (fn [id title status tags & {:as more}]
             (merge {:id id :project "p" :ref (str "p#" id) :title title :status status
                     :type :feature :priority :p2 :tags tags :blocked-by #{}}
                    more))
        projects [{:id "p"
                   :issues [(mk 1 "Epic stream" :in-progress #{"evals"} :parts #{2})
                            (mk 2 "Scorer part" :ready #{})
                            (mk 3 "Runner" :ready #{"cd" "evals"})
                            (mk 4 "Loose end" :inbox #{})
                            (mk 5 "Shipped" :done #{"cd"})]}]
        handler (ui/handler (fn [] projects))
        grouped (:body (get-page handler "/" "group=tag"))
        lane-titles (map second (re-seq #"<section class=\"lane\"><h2>([a-z]+)" grouped))]
    (testing "one lane per tag, untagged last, open issues only"
      (is (= ["cd" "evals" "untagged"] lane-titles))
      (is (not (str/includes? (subs grouped 0 (str/index-of grouped "<details")) "Shipped"))))
    (testing "an epic lends its tag, and a multi-tag issue shows in each lane"
      (is (= 2 (count (re-seq #"Runner</div>" grouped))))
      (is (= 1 (count (re-seq #"Scorer part</div>" grouped)))))
    (testing "each lane has the status columns"
      (is (= 3 (count (re-seq #"<h2>Inbox" grouped)))))
    (testing "the default board has no lanes and links the toggle"
      (let [plain (:body (get-page handler "/"))]
        (is (not (str/includes? plain "class=\"lane\"")))
        (is (str/includes? plain "href=\"/?group=tag\""))))))
