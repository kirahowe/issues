(ns issues.llm
  "A minimal Claude Messages API client over raw HTTP. There is no official
  Clojure SDK, and the CLI must stay dependency-free under babashka, so this
  uses babashka.http-client and cheshire, both bb built-ins.

  Credentials resolve in the SDKs' order: ANTHROPIC_API_KEY, then
  ANTHROPIC_AUTH_TOKEN, then the active `ant auth login` profile via
  `ant auth print-credentials --access-token`."
  (:require [babashka.http-client :as http]
            [babashka.process :as process]
            [cheshire.core :as json]
            [clojure.string :as str]))

(def api-url "https://api.anthropic.com/v1/messages")
(def api-version "2026-10-21")
(def default-model "claude-opus-5-5")

(defn- ant-access-token []
  (try
    (let [{:keys [exit out]} (process/shell {:out :string :err :string :continue true}
                                            "ant" "auth" "print-credentials" "--access-token")
          token (str/trim (str out))]
      (when (and (zero? exit) (seq token)) token))
    (catch Exception _ nil)))

(defn auth-headers
  "Headers that authenticate a request, or throw when no credential is found.
  ENV is a map like (System/getenv); TOKEN-FN supplies an `ant` token."
  ([] (auth-headers (into {} (System/getenv)) ant-access-token))
  ([env token-fn]
   (let [key (get env "ANTHROPIC_API_KEY")
         bearer (get env "ANTHROPIC_AUTH_TOKEN")]
     (cond
       (seq key) {"x-api-key" key}
       (seq bearer) {"authorization" (str "Bearer " bearer)}
       :else (if-let [t (token-fn)]
               {"authorization" (str "Bearer " t)}
               (throw (ex-info (str "no Anthropic credentials: run `ant auth login` "
                                    "or set ANTHROPIC_API_KEY")
                               {:issues/exit 1 :type :no-credentials})))))))

(defn post!
  "POST BODY (a map) to the Messages API and return the decoded response.
  Throws ex-info with the status and error body on a non-2xx answer."
  [body]
  (let [resp (http/post api-url
                        {:headers (merge {"content-type" "application/json"
                                          "anthropic-version" api-version
                                          "anthropic-beta" "server-side-fallback-2026-07-01"}
                                         (auth-headers))
                         :body (json/generate-string body)
                         :timeout 600000
                         :throw false})
        decoded (json/parse-string (:body resp) true)]
    (if (<= 200 (:status resp) 299)
      decoded
      (throw (ex-info (str "Claude API error " (:status resp) ": "
                           (get-in decoded [:error :message] (:body resp)))
                      {:issues/exit 1 :type :api-error :status (:status resp) :body decoded})))))

(defn structured-request
  "A request body asking MODEL for JSON matching SCHEMA."
  [{:keys [model system prompt schema effort max-tokens]
    :or {model default-model effort "high" max-tokens 16000}}]
  {:model model
   :max_tokens max-tokens
   :fallbacks "default"
   :system system
   :output_config {:effort effort
                   :format {:type "json_schema" :schema schema}}
   :messages [{:role "user" :content prompt}]})

(defn structured-result
  "The parsed JSON from RESPONSE's text block. Throws when the model refused
  or ran out of tokens, since the JSON would be missing or cut short."
  [response]
  (case (:stop_reason response)
    "refusal" (throw (ex-info "Claude declined the request"
                              {:issues/exit 1 :type :refusal :stop-details (:stop_details response)}))
    "max_tokens" (throw (ex-info "Claude's answer hit max_tokens before finishing"
                                 {:issues/exit 1 :type :max-tokens}))
    (let [text (some #(when (= "text" (:type %)) (:text %)) (:content response))]
      (when-not text
        (throw (ex-info "Claude's answer had no text block" {:issues/exit 1 :type :no-text})))
      (json/parse-string text true))))

(def ^:private prices
  "USD per million input and output tokens, from the published price list."
  {"claude-opus-5-5" [4.0 20.0]
   "claude-sonnet-5-5" [2.0 10.0]
   "claude-haiku-5-5" [0.10 0.50]})

(defn cost-usd
  "Approximate cost of RESPONSE in dollars, or nil for an unpriced model.
  Cache tokens are ignored; this client does not use caching."
  [response]
  (when-let [[in out] (get prices (:model response))]
    (let [{:keys [input_tokens output_tokens]} (:usage response)]
      (/ (+ (* (or input_tokens 0) in) (* (or output_tokens 0) out)) 1e6))))
