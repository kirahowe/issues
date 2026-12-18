(ns issues.llm-test
  (:require [clojure.test :refer [deftest is testing]]
            [issues.llm :as llm]))

(deftest auth-headers
  (testing "an API key wins, then an auth token, then the ant profile"
    (is (= {"x-api-key" "k"}
           (llm/auth-headers {"ANTHROPIC_API_KEY" "k" "ANTHROPIC_AUTH_TOKEN" "t"} (constantly "a"))))
    (is (= {"authorization" "Bearer t"}
           (llm/auth-headers {"ANTHROPIC_API_KEY" "" "ANTHROPIC_AUTH_TOKEN" "t"} (constantly "a"))))
    (is (= {"authorization" "Bearer a"} (llm/auth-headers {} (constantly "a")))))
  (testing "no credential at all is a clean CLI error"
    (let [e (try (llm/auth-headers {} (constantly nil)) (catch Exception e e))]
      (is (= 1 (:issues/exit (ex-data e))))
      (is (re-find #"ant auth login" (ex-message e))))))

(deftest structured-request-and-cost
  (let [body (llm/structured-request {:system "s" :prompt "p" :schema {:type "object"}})]
    (is (= "claude-opus-5-5" (:model body)))
    (is (= "default" (:fallbacks body)))
    (is (= {:effort "high" :format {:type "json_schema" :schema {:type "object"}}}
           (:output_config body))))
  (is (= 0.03 (llm/cost-usd {:model "claude-opus-5-5"
                             :usage {:input_tokens 2500 :output_tokens 1000}})))
  (is (nil? (llm/cost-usd {:model "something-else" :usage {}}))))

(deftest structured-result
  (is (= {:a 1} (llm/structured-result {:stop_reason "end_turn"
                                        :content [{:type "thinking"} {:type "text" :text "{\"a\":1}"}]})))
  (is (thrown? clojure.lang.ExceptionInfo
               (llm/structured-result {:stop_reason "end_turn" :content []}))))
