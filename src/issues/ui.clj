(ns issues.ui
  "A read-only local web view over one or more projects' issues: a board
  of open issues by status, and one page per issue with its details file
  rendered. Every request re-reads `.issues/` so CLI edits show up on
  refresh. Served by http-kit on 127.0.0.1 only."
  (:require [babashka.fs :as fs]
            [babashka.process :as process]
            [clojure.string :as str]
            [hiccup2.core :as h]
            [issues.markdown :as markdown]
            [issues.query :as query]
            [issues.store :as store]
            [org.httpkit.server :as server]))

(def css
  (str/join
   "\n"
   [":root{--bg:#f6f7f9;--fg:#1c1e21;--card:#fff;--muted:#6b7280;--line:#e5e7eb;--accent:#2563eb}"
    "@media(prefers-color-scheme:dark){:root{--bg:#111318;--fg:#e6e8eb;--card:#1b1e25;"
    "--muted:#9aa0a6;--line:#2a2e37;--accent:#7aa2f7}}"
    "*{box-sizing:border-box}"
    "body{margin:0;background:var(--bg);color:var(--fg);"
    "font:14px/1.45 -apple-system,BlinkMacSystemFont,'Segoe UI',sans-serif}"
    "header{padding:14px 24px;border-bottom:1px solid var(--line);display:flex;gap:18px;"
    "align-items:baseline;flex-wrap:wrap}"
    "h1{margin:0;font-size:18px}"
    "nav.projects a{margin-right:14px;color:var(--muted);text-decoration:none}"
    "nav.projects a.on{color:var(--fg);font-weight:600}"
    ".count{color:var(--muted);font-weight:400;margin-left:6px;font-size:12px}"
    "main.board{display:grid;grid-template-columns:repeat(5,minmax(210px,1fr));gap:12px;"
    "padding:16px 24px;overflow-x:auto}"
    ".lane{padding-top:8px}"
    ".lane>h2{margin:0;padding:8px 24px 0;font-size:15px}"
    ".lane main.board{padding-top:8px}"
    "nav.mode a{color:var(--muted);text-decoration:none;margin-right:10px}"
    "nav.mode a.on{color:var(--fg);font-weight:600}"
    ".column h2{font-size:12px;text-transform:uppercase;letter-spacing:.04em;"
    "color:var(--muted);margin:0 0 8px}"
    ".card{position:relative;display:block;background:var(--card);border:1px solid var(--line);"
    "border-left-width:4px;border-radius:6px;padding:8px 10px;margin-bottom:8px;"
    "color:inherit;text-decoration:none}"
    ".card:hover{border-color:var(--accent)}"
    ".card a.stretch{position:absolute;inset:0}"
    ".card .epic-ref{position:relative;font-size:12px;margin-top:4px}"
    ".badge{font-size:11px;border:1px solid var(--line);border-radius:10px;padding:0 6px;"
    "margin-left:auto;color:var(--fg)}"
    ".card-head{display:flex;gap:8px;font-size:12px;color:var(--muted)}"
    ".card-title{margin-top:4px}"
    ".pri-p0{border-left-color:#dc2626}.pri-p1{border-left-color:#f59e0b}"
    ".pri-p2{border-left-color:#3b82f6}.pri-p3{border-left-color:#9ca3af}"
    ".tags{margin-top:6px}"
    ".tag{font-size:11px;background:var(--bg);border:1px solid var(--line);"
    "border-radius:10px;padding:1px 7px;margin-right:4px}"
    ".blocked{margin-top:6px;font-size:12px;color:#dc2626}"
    "details.closed{padding:8px 24px 24px}"
    "details.closed summary{cursor:pointer;color:var(--muted)}"
    "details.closed li{margin:4px 0}"
    "a{color:var(--accent)}"
    ".muted{color:var(--muted)}"
    "main.issue{max-width:820px;padding:16px 24px}"
    "dl.meta{display:grid;grid-template-columns:max-content 1fr;gap:4px 16px;margin:0 0 20px}"
    "dt{color:var(--muted)}dd{margin:0}"
    ".markdown pre{background:var(--card);border:1px solid var(--line);padding:10px;"
    "border-radius:6px;overflow-x:auto}"
    ".markdown code{background:var(--card);border:1px solid var(--line);"
    "border-radius:4px;padding:0 4px}"
    ".markdown li.task{list-style:none;margin-left:-20px}"
    "a.back{color:var(--muted);text-decoration:none}"]))

(def columns
  "Board columns, in lifecycle order."
  [:inbox :ready :in-progress :review :blocked])

(defn- label [status] (str/capitalize (str/replace (name status) "-" " ")))
(defn- pri [issue] (some-> (:priority issue) name str/upper-case))
(defn- issue-href [issue] (str "/i/" (:project issue) "/" (:id issue)))
(defn- issue-label [issue multi?] (if multi? (:ref issue) (str "#" (:id issue))))

(defn page
  "A complete HTML document. OPTS: `:refresh?` reloads every 10 seconds."
  [title {:keys [refresh?]} & body]
  (str "<!doctype html>"
       (h/html
        [:html
         [:head
          [:meta {:charset "utf-8"}]
          [:meta {:name "viewport" :content "width=device-width, initial-scale=1"}]
          (when refresh? [:meta {:http-equiv "refresh" :content "10"}])
          [:title title]
          [:style (h/raw css)]]
         (into [:body] body)])))

(defn- context
  "What the views need to resolve epics and parts: the `:scope` (every
  issue of every project, so a filter never hides an epic) and its
  `:index`."
  [scope]
  {:scope scope :index (query/index-issues scope)})

(defn- progress-text
  [epic index]
  (let [{:keys [done total]} (query/progress epic index)] (str done "/" total)))

(defn card
  "ISSUE as a board card. CTX is from `context`: an epic gets a `done/total`
  badge and a part a link to each of its epics."
  [issue multi? {:keys [scope index]}]
  [:div.card {:class (str "pri-" (name (:priority issue :p2)))}
   [:a.stretch {:href (issue-href issue) :aria-label (:title issue)}]
   [:div.card-head
    [:span.id (issue-label issue multi?)]
    [:span.pri (pri issue)]
    [:span.type (name (:type issue :feature))]
    (when (query/epic? issue)
      [:span.badge {:title "parts done"} (progress-text issue index)])]
   [:div.card-title (:title issue)]
   (for [e (query/epics-of issue scope)]
     [:div.epic-ref [:a {:href (issue-href e) :title (:title e)} "↑ #" (:id e)]])
   (when-let [w (:workspace issue)]
     [:div.blocked "in workspace " w (when (:conflict issue) " (copies disagree)")])
   (when (seq (:tags issue))
     [:div.tags (for [t (sort (:tags issue))] [:span.tag t])])
   (when (seq (:blocked-by issue))
     [:div.blocked "blocked by " (str/join ", " (sort (:blocked-by issue)))])])

(defn- board-href
  "The board URL for FILTER-ID, GROUP (`:tag` or nil) and EPIC (an id or
  nil), keeping all three."
  ([filter-id group] (board-href filter-id group nil))
  ([filter-id group epic]
   (let [params (cond-> []
                  filter-id (conj (str "project=" filter-id))
                  group (conj "group=tag")
                  epic (conj (str "epic=" epic)))]
     (str "/" (when (seq params) (str "?" (str/join "&" params)))))))

(defn- project-nav
  "Links to each project's board. They drop any epic, since an epic id
  belongs to one project."
  [projects filter-id group]
  [:nav.projects
   [:a {:href (board-href nil group) :class (when-not filter-id "on")} "all"]
   (for [p projects]
     [:a {:href (board-href (:id p) group) :class (when (= filter-id (:id p)) "on")}
      (:id p)
      [:span.count (count (filter query/open? (:issues p)))]])])

(defn- group-nav
  [filter-id group epic]
  [:nav.mode
   [:a {:href (board-href filter-id nil epic) :class (when-not group "on")} "by status"]
   [:a {:href (board-href filter-id :tag epic) :class (when group "on")} "by tag"]])

(defn- columns-view
  "The status columns for ISSUES."
  [issues multi? ctx]
  (let [by-status (group-by :status issues)]
    [:main.board
     (for [status columns]
       [:section.column
        [:h2 (label status) [:span.count (count (by-status status))]]
        (for [issue (by-status status)] (card issue multi? ctx))])]))

(defn- lanes-view
  "One swimlane per tag over the open ISSUES, each with the status columns.
  Effective tags come from SCOPE, every issue of the shown projects, so an
  epic lends its tag to its parts; an issue with several tags shows in
  each lane."
  [issues scope multi? ctx]
  (for [{:keys [tag issues]} (query/group-by-tag issues scope)]
    [:section.lane
     [:h2 (or tag "untagged") [:span.count (count issues)]]
     (columns-view issues multi? ctx)]))

(defn- epic-parts
  "The parts, among ISSUES, of the epic with id EPIC in each shown project."
  [issues epic index]
  (mapcat #(query/parts-of % index)
          (filter #(and (= epic (:id %)) (query/epic? %)) issues)))

(defn board-page
  "The board over PROJECTS (each `{:id :issues}`), optionally narrowed to
  FILTER-ID when there are several. GROUP `:tag` lays it out as one
  swimlane per tag instead of one set of columns. EPIC, an issue id,
  narrows it to the parts of that epic, and needs FILTER-ID when there
  are several projects, since ids repeat across them. Epic badges and part
  links are resolved against every project's issues, whatever the filter."
  ([projects filter-id] (board-page projects filter-id nil nil))
  ([projects filter-id group] (board-page projects filter-id group nil))
  ([projects filter-id group asked-epic]
   (let [multi? (> (count projects) 1)
         unscoped? (and asked-epic multi? (nil? filter-id))
         epic (when-not unscoped? asked-epic)
         shown (if filter-id (filter #(= filter-id (:id %)) projects) projects)
         ctx (context (vec (mapcat :issues projects)))
         shown-issues (vec (mapcat :issues shown))
         all (if epic (epic-parts shown-issues epic (:index ctx)) shown-issues)
         by-status (group-by :status all)
         open-issues (query/by-priority (filter #((set columns) (:status %)) all))
         closed (concat (by-status :done) (by-status :dropped))
         title (if multi? "issues" (str (:id (first projects)) " issues"))]
     (page title {:refresh? true}
           [:header
            [:h1 title]
            (when multi? (project-nav projects filter-id group))
            (group-nav filter-id group epic)
            (when epic
              [:span.muted "parts of #" epic " "
               [:a {:href (board-href filter-id group)} "show all"]])
            (when unscoped?
              [:span.muted "pick a project to see the parts of #" asked-epic])]
           (if group
             (lanes-view open-issues shown-issues multi? ctx)
             (columns-view open-issues multi? ctx))
           [:details.closed
            [:summary "Done " (count (by-status :done))
             " · Dropped " (count (by-status :dropped))]
            [:ul (for [issue closed]
                   [:li [:a {:href (issue-href issue)} (issue-label issue multi?)]
                    " " (:title issue) [:span.muted " " (name (:status issue))]
                    (for [e (query/epics-of issue (:scope ctx))]
                      [:span.epic-ref " " [:a {:href (issue-href e) :title (:title e)}
                                           "↑ #" (:id e)]])])]]))))

(defn- set-cell [s] (if (seq s) (str/join ", " (sort-by str s)) "-"))

(defn issue-page
  "ISSUE's page. SCOPE is every issue of every project, to resolve the
  epics ISSUE belongs to and, for an epic, its parts with live status."
  [issue multi? scope]
  (let [href (fn [id] (str "/i/" (:project issue) "/" id))
        index (query/index-issues scope)
        epics (query/epics-of issue scope)
        parts (query/parts-of issue index)]
    (page (str (issue-label issue multi?) " " (:title issue)) {}
          [:header
           [:a.back {:href "/"} "← board"]
           [:h1 [:span.muted (issue-label issue multi?)] " " (:title issue)]]
          [:main.issue
           [:dl.meta
            [:dt "status"] [:dd (name (:status issue))
                            (when-let [w (:workspace issue)] (str " (in workspace " w ")"))]
            [:dt "type"] [:dd (name (:type issue))]
            [:dt "priority"] [:dd (pri issue)]
            [:dt "created"] [:dd (:created issue)]
            [:dt "updated"] [:dd (:updated issue)]
            [:dt "tags"] [:dd (set-cell (:tags issue))]
            (when (seq epics)
              (list [:dt "part of"]
                    [:dd (interpose ", " (for [e epics]
                                           [:a {:href (issue-href e)}
                                            (str "#" (:id e) " " (:title e))]))]))
            [:dt "blocked by"] [:dd (if (seq (:blocked-by issue))
                                      (interpose ", " (for [b (sort (:blocked-by issue))]
                                                        [:a {:href (href b)} (str "#" b)]))
                                      "-")]
            [:dt "related"] [:dd (set-cell (:related issue))]
            [:dt "file"] [:dd [:code (:file issue)]]]
           (when (query/epic? issue)
             (let [{:keys [dropped]} (query/progress issue index)]
               [:section.parts
                [:h2 "Parts"]
                [:p (progress-text issue index) " done"
                 (when (pos? dropped) (str ", " dropped " dropped")) " · "
                 [:a {:href (str "/?project=" (:project issue) "&epic=" (:id issue))}
                  "view parts on board"]]
                [:ul (for [p parts]
                       [:li [:a {:href (issue-href p)} (str "#" (:id p))] " " (:title p)
                        [:span.muted " " (name (:status p))]])]]))
           (if-let [text (store/read-details issue)]
             (markdown/render text)
             [:p.muted "No details file yet. Run "
              [:code (str "issues details " (:id issue))] " to create one."])])))

(defn- parse-query
  [query-string]
  (into {}
        (for [pair (str/split (str query-string) #"&")
              :when (seq pair)
              :let [[k v] (str/split pair #"=" 2)]]
          [k (java.net.URLDecoder/decode (str v) "UTF-8")])))

(defn- html-response
  [status body]
  {:status status
   :headers {"Content-Type" "text/html; charset=utf-8"}
   :body body})

(defn- find-issue
  [projects project-id id]
  (some (fn [p]
          (when (= project-id (:id p))
            (first (filter #(= id (:id %)) (:issues p)))))
        projects))

(defn handler
  "A Ring handler over LOAD, a function returning the current vector of
  projects (each `{:id :issues}`). Routes: `/` (board; `?project=`
  filters, `?group=tag` lays it out as swimlanes and `?epic=N` narrows it
  to that epic's parts) and `/i/<project>/<id>`; anything else is 404."
  [load]
  (fn [{:keys [uri query-string]}]
    (let [projects (load)
          multi? (> (count projects) 1)]
      (if-let [[_ project-id id] (re-matches #"/i/([^/]+)/(\d+)" uri)]
        (if-let [issue (find-issue projects project-id (parse-long id))]
          (html-response 200 (issue-page issue multi? (vec (mapcat :issues projects))))
          (html-response 404 (page "not found" {} [:p "no such issue"])))
        (if (= "/" uri)
          (html-response 200 (let [params (parse-query query-string)]
                               (board-page projects (get params "project")
                                           (when (= "tag" (get params "group")) :tag)
                                           (some-> (get params "epic") parse-long))))
          (html-response 404 (page "not found" {} [:p "no such page"])))))))

(defn start!
  "Serve `(handler load)` on 127.0.0.1:PORT (0 picks a free port). Returns
  `{:port :url :stop}`."
  [{:keys [load port]}]
  (let [s (server/run-server (handler load)
                             {:ip "127.0.0.1" :port port :legacy-return-value? false})
        actual (server/server-port s)]
    {:port actual
     :url (str "http://127.0.0.1:" actual "/")
     :stop (fn [] (server/server-stop! s))}))

(defn open-browser!
  "Open URL in the default browser; silently does nothing when no opener
  is available."
  [url]
  (when-let [opener (some #(when (fs/which %) %) ["open" "xdg-open"])]
    (try
      (process/shell {:out :discard :err :discard} opener url)
      (catch Exception _ nil))))
