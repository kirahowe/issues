(ns issues.query
  "Pure filtering, sorting and selection over issue maps.

  Works on issues from one project or many. Cross-project functions rely on
  `:project` being set on each issue, as `issues.project/read-project`
  does; `:blocked-by` ids are always resolved within the issue's own
  project."
  (:require [clojure.string :as str]
            [issues.issue :as issue]))

(def status-rank
  "Status -> position in the lifecycle, for sorting."
  (zipmap issue/statuses (range)))

(def priority-rank
  "Priority -> rank, `:p0` first."
  (zipmap issue/priorities (range)))

(defn open?
  "True when ISSUE's status counts as still-open work."
  [issue]
  (contains? issue/open-statuses (:status issue)))

(defn matches?
  "True when ISSUE satisfies every non-nil criterion in CRITERIA: `:status`,
  `:type`, `:priority` by equality, `:tag` by membership in `:tags`, and
  `:text` as a case-insensitive substring of the title. When ISSUE carries
  `:effective-tags` (see `with-effective-tags`), `:tag` matches those, so
  an epic's tag finds its parts."
  [issue {:keys [status type priority tag text]}]
  (and (or (nil? status) (= status (:status issue)))
       (or (nil? type) (= type (:type issue)))
       (or (nil? priority) (= priority (:priority issue)))
       (or (nil? tag) (contains? (set (or (:effective-tags issue) (:tags issue))) tag))
       (or (nil? text)
           (str/includes? (str/lower-case (str (:title issue))) (str/lower-case text)))))

(defn filter-issues
  "The issues in ISSUES that satisfy CRITERIA (see `matches?`)."
  [issues criteria]
  (filterv #(matches? % criteria) issues))

(defn- rank-priority [issue] (get priority-rank (:priority issue) 99))
(defn- rank-status [issue] (get status-rank (:status issue) 99))
(defn- project-key [issue] (str (:project issue)))

(defn by-priority
  "ISSUES sorted by priority (`:p0` first), then project, then id."
  [issues]
  (vec (sort-by (juxt rank-priority project-key :id) issues)))

(defn sort-issues
  "ISSUES sorted by lifecycle position, then priority, then project, then
  id."
  [issues]
  (vec (sort-by (juxt rank-status rank-priority project-key :id) issues)))

(defn index-issues
  "Map of `[project id]` -> issue over ISSUES, for blocker lookups."
  [issues]
  (into {} (map (juxt (juxt :project :id) identity)) issues))

(defn blocked?
  "True when any of ISSUE's blockers, looked up in INDEX (from
  `index-issues`) within the same project, is still open. Blockers that are
  done, dropped, or missing do not block; a missing one is a doctor
  finding, not a reason to stall."
  [issue index]
  (boolean (some (fn [blocker]
                   (some-> (get index [(:project issue) blocker]) open?))
                 (:blocked-by issue))))

(defn next-issue
  "The highest-priority `:ready` issue in ISSUES that no open issue blocks,
  or nil. An issue another working copy holds (it has `:workspace`) is
  that copy's to pick up, so it is skipped."
  [issues]
  (let [index (index-issues issues)]
    (->> issues
         (filter #(= :ready (:status %)))
         (remove :workspace)
         (remove #(blocked? % index))
         by-priority
         first)))

(defn inbox
  "The `:inbox` issues in ISSUES, by priority."
  [issues]
  (by-priority (filter #(= :inbox (:status %)) issues)))

(defn counts
  "Number of issues per status (every status present, zero when absent)
  plus `:total`."
  [issues]
  (let [freq (frequencies (map :status issues))]
    (-> (into {} (map (fn [s] [s (get freq s 0)])) issue/statuses)
        (assoc :total (count issues)))))

(defn attention
  "What needs whose attention: `:kira` (in review), `:claude` (inbox and
  ready), and `:blocked`, each by priority."
  [issues]
  (let [with-status (fn [pred] (by-priority (filter #(pred (:status %)) issues)))]
    {:kira (with-status #{:review})
     :claude (with-status #{:inbox :ready})
     :blocked (with-status #{:blocked})}))

;;;; Epics

(defn epic?
  "True when ISSUE lists any parts, which is all that makes it an epic."
  [issue]
  (boolean (seq (:parts issue))))

(defn parts-of
  "The part issues of EPIC that exist in INDEX (from `index-issues`),
  looked up in EPIC's own project and sorted by id. A part with no issue is
  a doctor finding, so it is left out here."
  [epic index]
  (->> (:parts epic)
       (keep #(get index [(:project epic) %]))
       (sort-by :id)
       vec))

(defn epics-of
  "The issues in ISSUES, from ISSUE's own project, that list ISSUE as a
  part."
  [issue issues]
  (->> issues
       (filter #(and (= (:project issue) (:project %))
                     (contains? (set (:parts %)) (:id issue))))
       (sort-by :id)
       vec))

(defn progress
  "How far EPIC's parts have got, as `{:done :total :open :dropped}`.
  `:total` counts done plus open parts, so progress reads `done/total`: a
  dropped part is no longer work to do, and a missing one is not a part."
  [epic index]
  (let [parts (parts-of epic index)
        done (count (filter #(= :done (:status %)) parts))
        open (count (filter open? parts))]
    {:done done
     :total (+ done open)
     :open open
     :dropped (count (filter #(= :dropped (:status %)) parts))}))

(defn- inherited-index
  "Map of `[project child-id]` -> the union of the tags of every issue in
  ISSUES that lists that child in `:parts`."
  [issues]
  (reduce (fn [acc epic]
            (reduce (fn [acc child]
                      (update acc [(:project epic) child] (fnil into #{}) (:tags epic)))
                    acc
                    (:parts epic)))
          {}
          issues))

(defn effective-tags
  "ISSUE's own `:tags` plus those of every issue in ISSUES (the whole
  scope, not a filtered view) that lists it in `:parts`. One level only:
  an epic's own inherited tags are not passed on, so a stream's tag
  reaches its direct parts and no further."
  [issue issues]
  (into (set (:tags issue)) (get (inherited-index issues) [(:project issue) (:id issue)])))

(defn with-effective-tags
  "ISSUES, each with `:effective-tags` computed against ISSUES as a whole.
  Compute this once over the full scope before filtering, so an epic that
  the filter drops still lends its tags."
  [issues]
  (let [index (inherited-index issues)]
    (mapv #(assoc % :effective-tags
                  (into (set (:tags %)) (get index [(:project %) (:id %)])))
          issues)))

(defn group-by-tag
  "ISSUES grouped into `[{:tag :issues :counts}]`, by tag name, each group's
  issues in `sort-issues` order and `:counts` as in `counts`. An issue
  with several effective tags appears in each group; issues with none go
  last under `:tag nil`, only when there are any. Effective tags come from
  SCOPE (default ISSUES), so a caller showing a filtered subset passes the
  full collection as SCOPE."
  ([issues] (group-by-tag issues issues))
  ([issues scope]
   (let [index (inherited-index scope)
         tags-of (fn [i] (into (set (:tags i)) (get index [(:project i) (:id i)])))
         by-tag (reduce (fn [acc i]
                          (let [ts (tags-of i)]
                            (reduce #(update %1 %2 (fnil conj []) i) acc (or (seq ts) [nil]))))
                        {}
                        issues)
         group (fn [tag] {:tag tag
                          :issues (sort-issues (get by-tag tag))
                          :counts (counts (get by-tag tag))})]
     (vec (concat (map group (sort (remove nil? (keys by-tag))))
                  (when (contains? by-tag nil) [(group nil)]))))))

(defn tag-counts
  "Each effective tag in ISSUES with its number of issues, as
  `[{:tag :open :total}]` by tag name. `:open` counts issues still open."
  [issues]
  (->> (group-by-tag issues)
       (remove #(nil? (:tag %)))
       (mapv (fn [{:keys [tag issues]}]
               {:tag tag :open (count (filter open? issues)) :total (count issues)}))))
