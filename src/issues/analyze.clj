(ns issues.analyze
  "The intelligence-layer seam. An analyzer is a method of `analyze`,
  keyed by kind, that takes the whole snapshot and returns insight maps:

      {:kind :duplicate :analyzer :duplicate-titles
       :issues [\"secrets#12\" \"clj-llm#3\"] :score 0.75
       :note \"shared: age backend\" :found-at \"2026-09-01T17:40:00Z\"}

  v0 ships one deterministic analyzer. Embedding- or LLM-backed ones add
  a method here and nothing else changes: same input, same output shape,
  same persistence."
  (:require [babashka.fs :as fs]
            [clojure.edn :as edn]
            [clojure.pprint :as pprint]
            [clojure.set :as set]
            [clojure.string :as str]
            [issues.config :as config]
            [issues.llm :as llm]
            [issues.query :as query]
            [issues.snapshot :as snapshot]))

(defmulti analyze
  "Run the analyzer KIND over SNAPSHOT with OPTS, returning a vector of
  insight maps."
  (fn [kind _snapshot _opts] kind))

(def kinds
  "Every analyzer `run-all` runs, in order."
  [:duplicate-titles])

(def opt-in-kinds
  "Analyzers that only run when asked for by name, because they call a paid
  API over the network."
  [:llm-clusters])

(def stopwords
  "Words that carry no signal for title similarity."
  #{"a" "an" "the" "to" "of" "for" "and" "in" "on" "with" "from" "is" "be" "it"
    "as" "at" "by" "or" "into" "when" "that"})

(defn tokens
  "The set of meaningful lower-cased words in TITLE: split on anything that
  is not a letter or digit, dropping stopwords and single characters."
  [title]
  (->> (str/split (str/lower-case (str title)) #"[^a-z0-9]+")
       (remove #(< (count %) 2))
       (remove stopwords)
       set))

(defn jaccard
  "Jaccard similarity of sets A and B: intersection over union, 0.0 when
  either is empty."
  [a b]
  (if (or (empty? a) (empty? b))
    0.0
    (double (/ (count (set/intersection a b))
               (count (set/union a b))))))

(defmethod analyze :duplicate-titles
  [_ snap {:keys [threshold include-closed?] :or {threshold 0.5}}]
  (let [issues (cond->> (snapshot/all-issues snap)
                 (not include-closed?) (filter query/open?))
        items (vec (for [issue issues
                         :let [t (tokens (:title issue))]
                         :when (>= (count t) 2)]
                     {:issue issue :tokens t}))
        pairs (for [x (range (count items))
                    y (range (inc x) (count items))
                    :let [a (items x)
                          b (items y)
                          score (jaccard (:tokens a) (:tokens b))]
                    :when (>= score threshold)]
                {:kind :duplicate
                 :analyzer :duplicate-titles
                 :issues [(:ref (:issue a)) (:ref (:issue b))]
                 :score (/ (Math/round (* 100 score)) 100.0)
                 :note (str "shared: "
                            (str/join " " (sort (set/intersection (:tokens a) (:tokens b)))))
                 :found-at (:scanned-at snap)})]
    (vec (sort-by (juxt (comp - :score) :issues) pairs))))

(def llm-clusters-schema
  {:type "object"
   :additionalProperties false
   :required ["duplicates" "clusters"]
   :properties
   {:duplicates
    {:type "array"
     :items {:type "object"
             :additionalProperties false
             :required ["issues" "confidence" "reason"]
             :properties {:issues {:type "array" :items {:type "string"}}
                          :confidence {:type "number"}
                          :reason {:type "string"}}}}
    :clusters
    {:type "array"
     :items {:type "object"
             :additionalProperties false
             :required ["name" "issues" "reason"]
             :properties {:name {:type "string"}
                          :issues {:type "array" :items {:type "string"}}
                          :reason {:type "string"}}}}}})

(def llm-clusters-system
  "You review a personal issue tracker that spans several software projects.
You get every issue at once: a ref like project#id, its metadata and any
details text. Find two things.

Duplicates: two or more issues that describe the same piece of work, so doing
one would close the others. Different wording, different projects or one
being a subset of the other still count. Related but separate work does not.
Give each a confidence between 0 and 1 and a one-sentence reason naming the
shared work.

Clusters: groups of three or more issues that share a root cause, a
component or a theme, so they would be cheaper to plan or fix together. Name
each cluster in a few words and say in one sentence why the issues belong
together. An issue may sit in more than one cluster. Skip clusters that are
just a project name or an issue type.

Use only refs that appear in the input. Return empty arrays when nothing
qualifies; a forced match is worse than none.")

(defn- issue-block
  [issue]
  (str "## " (:ref issue) ": " (:title issue) "\n"
       "type " (some-> (:type issue) name)
       ", status " (some-> (:status issue) name)
       ", priority " (some-> (:priority issue) name)
       (when (seq (:tags issue)) (str ", tags " (str/join " " (sort (:tags issue)))))
       "\n"
       (when-let [d (some-> (:details-text issue) str/trim not-empty)]
         (str "\n" d "\n"))))

(defn llm-clusters-prompt
  "The user turn listing ISSUES for the LLM analyzer."
  [issues]
  (str "Here are " (count issues) " issues.\n\n"
       (str/join "\n" (map issue-block issues))))

(defn- known-refs
  "REFS restricted to KNOWN, deduplicated, in input order."
  [known refs]
  (vec (distinct (filter known refs))))

(defmethod analyze :llm-clusters
  [_ snap {:keys [include-closed? call-fn model log-fn]
           :or {call-fn llm/post!
                log-fn #(binding [*out* *err*] (println %))}}]
  (let [issues (cond->> (snapshot/all-issues snap)
                 (not include-closed?) (filter query/open?))
        known (set (map :ref issues))]
    (if (< (count issues) 2)
      []
      (let [response (call-fn (llm/structured-request
                               (cond-> {:system llm-clusters-system
                                        :prompt (llm-clusters-prompt issues)
                                        :schema llm-clusters-schema}
                                 model (assoc :model model))))
            {:keys [duplicates clusters]} (llm/structured-result response)
            found-at (:scanned-at snap)
            dupes (for [{:keys [issues confidence reason]} duplicates
                        :let [refs (known-refs known issues)]
                        :when (>= (count refs) 2)]
                    {:kind :duplicate
                     :analyzer :llm-clusters
                     :issues refs
                     :score (/ (Math/round (* 100 (double (max 0 (min 1 confidence))))) 100.0)
                     :note reason
                     :found-at found-at})
            groups (for [{:keys [name issues reason]} clusters
                         :let [refs (known-refs known issues)]
                         :when (>= (count refs) 2)]
                     {:kind :cluster
                      :analyzer :llm-clusters
                      :issues refs
                      :note (str name ": " reason)
                      :found-at found-at})]
        (when-let [cost (llm/cost-usd response)]
          (log-fn (format "llm-clusters: %s, %d in / %d out tokens, about $%.2f"
                          (:model response)
                          (get-in response [:usage :input_tokens] 0)
                          (get-in response [:usage :output_tokens] 0)
                          cost)))
        (vec (concat (sort-by (juxt (comp - :score) :issues) dupes) groups))))))

(defn run-all
  "Every analyzer in `kinds` over SNAP, concatenated."
  [snap opts]
  (vec (mapcat #(analyze % snap opts) kinds)))

(defn insights-path
  "Where insights persist by default: `<data-dir>/insights.edn`."
  []
  (str (fs/path (config/data-dir) "insights.edn")))

(defn load-insights
  "The insights saved at PATH, or `[]` when there are none."
  [path]
  (if (fs/exists? path)
    (vec (edn/read-string (slurp path)))
    []))

(defn save-insights!
  "Write INSIGHTS to PATH, creating parent directories as needed."
  [path insights]
  (fs/create-dirs (fs/parent path))
  (spit path (with-out-str (pprint/pprint insights))))
