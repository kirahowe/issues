(ns issues.criteria
  "The acceptance criteria checklist in an issue's details markdown, and
  whether it is ready to hand to Kira for review.

  Criteria are the top-level `- [ ]` / `- [x]` items under
  `## Acceptance criteria`. A checked item backs up its claim with one or
  more nested receipt lines, the evidence a reviewer can check:

      - [x] `issues tui` lists every issue in review
        - Receipt: `bb test issues.tui-test` passed, 8 tests, at faf954a

  Indented lines that are not receipts (a wrapped item, say) are part of
  the item's text. Every function here is pure."
  (:require [clojure.string :as str]
            [issues.issue :as issue]))

(def ^:private item-pattern #"^[-*] \[([ xX])\]\s*(.*)$")
(def ^:private receipt-pattern #"(?i)^\s+[-*]\s+receipts?:\s*(.*)$")

(defn- section
  "The lines under the `## Acceptance criteria` heading of TEXT, up to the
  next heading of level one or two, or nil when TEXT has no such section."
  [text]
  (let [heading? #(re-matches #"(?i)^##\s+acceptance criteria\s*$" %)
        from (drop-while (complement heading?) (str/split-lines (or text "")))]
    (when (seq from)
      (take-while #(not (re-find #"^#{1,2}\s" %)) (rest from)))))

(defn- h2-sections
  "TEXT split at its `## ` headings into `[{:name s :lines [s]}]`, in file
  order. The lines before the first heading belong to a section named nil."
  [text]
  (->> (str/split-lines (or text ""))
       (reduce (fn [acc line]
                 (if-let [[_ heading] (re-matches #"(?i)^##\s+(.*?)\s*$" line)]
                   (conj acc {:name heading :lines []})
                   (update-in acc [(dec (count acc)) :lines] conj line)))
               [{:name nil :lines []}])))

(def ^:private template-sections
  (rest (h2-sections (issue/details-template {:title ""}))))

(def ^:private section-names (mapv :name template-sections))

(defn- canonical-name
  "The template's spelling of the heading of section G, or nil when G is
  not one of the template's sections."
  [g]
  (some #(when (.equalsIgnoreCase ^String % (str (:name g))) %) section-names))

(defn- receipted-items
  "The text of each checklist item in LINES that has a nested receipt line."
  [lines]
  (first
   (reduce (fn [[found item] line]
             (let [[_ _ item-text] (re-matches item-pattern line)]
               (cond
                 item-text [found (str/trim item-text)]
                 (and item (re-matches receipt-pattern line)) [(conj found item) nil]
                 (re-find #"^\s+\S" line) [found item]
                 :else [found nil])))
           [[] nil]
           lines)))

(defn structure
  "Problems in the layout of TEXT (details markdown) as
  `[{:kind k :severity s :msg s}]`, empty when it is sound.

  Errors: `:duplicate-section` (a Context, Acceptance criteria, Plan or Log
  heading more than once) and `:criteria-outside-section` (a checklist item
  with a nested receipt outside Acceptance criteria). Warning:
  `:section-order` (the sections present are not in template order). A
  missing section is not a problem here; `parse` tells missing criteria."
  [text]
  (let [groups (h2-sections text)
        named (keep canonical-name groups)
        dups (for [[name n] (frequencies named) :when (> n 1)]
               {:kind :duplicate-section :severity :error
                :msg (str n " ## " name " sections; merge them into one")})
        strays (for [g groups
                     :when (not= "Acceptance criteria" (canonical-name g))
                     item (receipted-items (:lines g))]
                 {:kind :criteria-outside-section :severity :error
                  :msg (str "criterion outside ## Acceptance criteria: " item)})
        present (distinct named)
        order (when (not= present (filter (set present) section-names))
                [{:kind :section-order :severity :warning
                  :msg (str "sections out of order; expected "
                            (str/join ", " section-names))}])]
    (vec (concat dups strays order))))

(defn parse
  "The acceptance criteria in TEXT (details markdown) as
  `[{:text s :checked? bool :receipts [s]}]`, or nil when TEXT has no
  acceptance criteria section. Items with no text (the empty `- [ ]` the
  details template starts with) are skipped, as are blank receipts."
  [text]
  (when-let [lines (section text)]
    (->> lines
         ;; IN is where an indented plain line belongs: :text after an item
         ;; line, :receipt after a receipt line, which it continues.
         (reduce (fn [[items in] line]
                   (let [last-at (dec (count items))
                         receipt (second (re-matches receipt-pattern line))]
                     (if-let [[_ mark item-text] (re-matches item-pattern line)]
                       [(conj items {:text (str/trim item-text)
                                     :checked? (not= " " mark)
                                     :receipts []})
                        :text]
                       (cond
                         (or (empty? items) (not (re-find #"^\s+\S" line))) [items nil]
                         receipt [(update-in items [last-at :receipts] conj (str/trim receipt))
                                  :receipt]
                         (= :receipt in)
                         [(update-in items [last-at :receipts]
                                     #(conj (pop %) (str (peek %) " " (str/trim line))))
                          :receipt]
                         (= :text in)
                         [(update-in items [last-at :text] str " " (str/trim line)) :text]
                         :else [items in]))))
                 [[] nil])
         first
         (map (fn [c] (update c :receipts #(filterv (complement str/blank?) (map str/trim %)))))
         (remove #(str/blank? (:text %)))
         vec)))

(defn summary
  "Counts over CRITERIA (from `parse`): `:total`, `:checked`, and
  `:receipted` (checked with at least one receipt)."
  [criteria]
  {:total (count criteria)
   :checked (count (filter :checked? criteria))
   :receipted (count (filter #(and (:checked? %) (seq (:receipts %))) criteria))})

(defn gaps
  "Why the issue whose details are TEXT is not ready for review, as a
  vector of human-readable strings; empty when every criterion is checked
  and has a receipt. A structure error (see `structure`) is reported alone,
  since the criteria parsed from a malformed file cannot be trusted."
  [text]
  (let [criteria (parse text)
        errors (filter #(= :error (:severity %)) (structure text))]
    (cond
      (seq errors) (mapv :msg errors)
      (nil? text) ["no details file with acceptance criteria"]
      (nil? criteria) ["no ## Acceptance criteria section"]
      (empty? criteria) ["no acceptance criteria listed"]
      :else (vec (concat
                  (for [c criteria :when (not (:checked? c))]
                    (str "unchecked: " (:text c)))
                  (for [c criteria :when (and (:checked? c) (empty? (:receipts c)))]
                    (str "no receipt: " (:text c))))))))

(defn listed?
  "True when TEXT lists at least one acceptance criterion."
  [text]
  (boolean (seq (parse text))))

(defn headings
  "The `##` headings of TEXT, in file order."
  [text]
  (vec (keep :name (h2-sections text))))

(defn- trim-blank [lines]
  (->> lines (drop-while str/blank?) reverse (drop-while str/blank?) reverse vec))

(defn- has-h1?
  "True when TEXT has a `# ` heading outside a code fence."
  [text]
  (first (reduce (fn [[found fenced?] line]
                   (cond
                     (re-find #"^\s{0,3}(```|~~~)" line) [found (not fenced?)]
                     (and (not fenced?) (re-matches #"#\s.*" line)) [true fenced?]
                     :else [found fenced?]))
                 [false false]
                 (str/split-lines text))))

(defn- stub? [line]
  (some-> (re-matches item-pattern line) (nth 2) str/blank?))

(defn compose-details
  "The details markdown for an issue titled TITLE from BODY (the sections
  without the title heading, or nil) and ACS (criterion strings appended to
  Acceptance criteria). Sections the template has and BODY lacks are filled
  from the template, in template order; any other section follows them.
  Returns `{:text s}`, or `{:errors [s]}` when BODY has a `# ` heading, text
  before its first `##` heading, or fails `structure`."
  [title body acs]
  (let [body (or body "")
        [preamble & groups] (h2-sections body)
        problems (concat
                  (when (has-h1? body)
                    ["the body has a # heading; the title is added for you, start at ## sections"])
                  (when (and (not (has-h1? body))
                             (some (complement str/blank?) (:lines preamble)))
                    ["text before the first ## heading; put it under ## Context"])
                  (map :msg (filter #(= :error (:severity %)) (structure body))))]
    (if (seq problems)
      {:errors (vec problems)}
      (let [given (into {} (keep (fn [g]
                                         (when-let [n (canonical-name g)]
                                           [n (trim-blank (:lines g))])))
                        groups)
            ac-name "Acceptance criteria"
            filled (for [{:keys [name lines]} template-sections
                         :let [base (or (given name) (trim-blank lines))]]
                     [name (if (and (= name ac-name) (seq acs))
                             (into (vec (remove stub? base)) (map #(str "- [ ] " %) acs))
                             base)])
            extra (for [g groups :when (not (canonical-name g))]
                    [(:name g) (trim-blank (:lines g))])
            render (fn [[name lines]]
                     (str "## " name "\n"
                          (when (seq lines) (str "\n" (str/join "\n" lines) "\n"))))]
        {:text (str "# " title "\n\n" (str/join "\n" (map render (concat filled extra))))}))))
