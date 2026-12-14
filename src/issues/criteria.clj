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

(defn- fenced
  "For each of LINES, true when it opens, closes or sits inside a code
  fence, where a `#` line or a checklist item is example text, not
  structure."
  [lines]
  (first (reduce (fn [[mask open?] line]
                   (let [delim? (boolean (re-find #"^\s{0,3}(```|~~~)" line))]
                     [(conj mask (or open? delim?)) (if delim? (not open?) open?)]))
                 [[] false]
                 lines)))

(defn- structural
  "LINES with every fenced line (see `fenced`) replaced by nil."
  [lines]
  (mapv #(when-not %2 %1) lines (fenced lines)))

(defn- section-range
  "The line indexes `[from to)` of the lines under the `## Acceptance
  criteria` heading of LINES, up to the next heading of level one or two, or
  nil when LINES has no such heading. Headings in code fences don't count."
  [lines]
  (let [ls (structural lines)
        heading? #(re-matches #"(?i)^##\s+acceptance criteria\s*$" (str %))
        h (first (keep-indexed #(when (heading? %2) %1) ls))]
    (when h
      [(inc h) (or (first (keep-indexed #(when (and (> %1 h) (re-find #"^#{1,2}\s" (str %2))) %1)
                                        ls))
                   (count lines))])))

(defn- h2-sections
  "TEXT split at its `## ` headings into `[{:name s :lines [s]}]`, in file
  order. The lines before the first heading belong to a section named nil.
  A heading in a code fence is part of its section's lines."
  [text]
  (let [lines (str/split-lines (or text ""))]
    (->> (map vector lines (fenced lines))
         (reduce (fn [acc [line fenced?]]
                   (if-let [[_ heading] (and (not fenced?)
                                             (re-matches #"(?i)^##\s+(.*?)\s*$" line))]
                     (conj acc {:name heading :lines []})
                     (update-in acc [(dec (count acc)) :lines] conj line)))
                 [{:name nil :lines []}]))))

(def ^:private template-sections
  (rest (h2-sections (issue/details-template {:title ""}))))

(def ^:private section-names (mapv :name template-sections))

(defn- canonical-name
  "The template's spelling of the heading of section G, or nil when G is
  not one of the template's sections."
  [g]
  (some #(when (.equalsIgnoreCase ^String % (str (:name g))) %) section-names))

(defn- receipted-items
  "The text of each checklist item in LINES that has a nested receipt line,
  leaving out examples in code fences."
  [lines]
  (first
   (reduce (fn [[found item] line]
             (let [[_ _ item-text] (some->> line (re-matches item-pattern))]
               (cond
                 (nil? line) [found nil]
                 item-text [found (str/trim item-text)]
                 (and item (re-matches receipt-pattern line)) [(conj found item) nil]
                 (re-find #"^\s+\S" line) [found item]
                 :else [found nil])))
           [[] nil]
           (structural lines))))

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

(defn- items
  "The items `parse` returns, each also with `:start` and `:end`, the
  half-open range of TEXT's line indexes holding the item, its wrapped
  text and its receipts. Nil when TEXT has no acceptance criteria section."
  [text]
  (let [lines (vec (str/split-lines (or text "")))
        mask (fenced lines)]
    (when-let [[from to] (section-range lines)]
      (->> (map-indexed (fn [i line] [(+ from i) line]) (subvec lines from to))
           ;; IN is where an indented plain line belongs: :text after an item
           ;; line, :receipt after a receipt line, which it continues.
           (reduce (fn [[items in] [i line]]
                     (let [last-at (dec (count items))
                           receipt (second (re-matches receipt-pattern line))
                           reach #(assoc-in % [last-at :end] (inc i))]
                       (if-let [[_ mark item-text] (when-not (mask i)
                                                     (re-matches item-pattern line))]
                         [(conj items {:text (str/trim item-text)
                                       :checked? (not= " " mark)
                                       :receipts []
                                       :start i :end (inc i)})
                          :text]
                         (cond
                           (or (empty? items) (not (re-find #"^\s+\S" line))) [items nil]
                           receipt [(-> items reach
                                        (update-in [last-at :receipts] conj (str/trim receipt)))
                                    :receipt]
                           (= :receipt in)
                           [(-> items reach
                                (update-in [last-at :receipts]
                                           #(conj (pop %) (str (peek %) " " (str/trim line)))))
                            :receipt]
                           (= :text in)
                           [(-> items reach (update-in [last-at :text] str " " (str/trim line)))
                            :text]
                           :else [items in]))))
                   [[] nil])
           first
           (map (fn [c] (update c :receipts #(filterv (complement str/blank?) (map str/trim %)))))
           (remove #(str/blank? (:text %)))
           vec))))

(defn parse
  "The acceptance criteria in TEXT (details markdown) as
  `[{:text s :checked? bool :receipts [s]}]`, or nil when TEXT has no
  acceptance criteria section. Items with no text (the empty `- [ ]` the
  details template starts with) are skipped, as are blank receipts."
  [text]
  (some->> (items text) (mapv #(select-keys % [:text :checked? :receipts]))))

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
  (boolean (some #(re-matches #"#\s.*" (str %)) (structural (str/split-lines text)))))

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

(defn item-spans
  "Where each criterion `parse` returns sits in TEXT, in the same order, as
  `[{:start i :end j}]`: line indexes, `j` exclusive, covering the item
  line, its wrapped text and its receipts. Nil when TEXT has no criteria
  section."
  [text]
  (some->> (items text) (mapv #(select-keys % [:start :end]))))

(defn- edit-lines
  "TEXT with its lines (split so that joining restores them exactly)
  replaced by F's result."
  [text f]
  (str/join "\n" (f (vec (str/split text #"\n" -1)))))

(defn set-checked
  "TEXT with criterion N (1-based, as numbered by `parse`) checked or
  unchecked per CHECKED?, and RECEIPTS added as nested receipt lines after
  it. Receipts already there stay. Everything else is untouched."
  [text n checked? receipts]
  (let [{:keys [start end]} (nth (item-spans text) (dec n))]
    (edit-lines
     text
     (fn [ls]
       (vec (concat (subvec ls 0 start)
                    [(str/replace (ls start) #"^([-*] \[)[ xX]" (str "$1" (if checked? "x" " ")))]
                    (subvec ls (inc start) end)
                    (map #(str "  - Receipt: " %) receipts)
                    (subvec ls end)))))))

(defn add-criterion
  "TEXT with the unchecked criterion S added at the end of its Acceptance
  criteria section. The template's empty `- [ ]` is replaced when it is the
  only item. Without a section, one is added before Plan or Log, else at
  the end."
  [text s]
  (let [item (str "- [ ] " s)]
    (edit-lines
     text
     (fn [ls]
       (if-let [[from to] (section-range ls)]
         (let [stub-at (when (empty? (parse text))
                         (first (filter #(stub? (ls %)) (range from to))))
               last-at (last (remove #(str/blank? (ls %)) (range from to)))]
           (cond
             stub-at (assoc ls stub-at item)
             last-at (vec (concat (subvec ls 0 (inc last-at)) [item] (subvec ls (inc last-at))))
             :else (vec (concat (subvec ls 0 from) ["" item ""] (subvec ls to)))))
         (let [heading "## Acceptance criteria"
               before (first (keep-indexed
                              #(when (re-matches #"(?i)^##\s+(plan|log)\s*$" (str %2)) %1)
                              (structural ls)))]
           (if before
             (vec (concat (subvec ls 0 before) [heading "" item ""] (subvec ls before)))
             (into (if (= "" (peek ls)) (pop ls) ls) ["" heading "" item ""]))))))))
