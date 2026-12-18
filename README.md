# issues

A per-project issue tracker plus a control plane that aggregates every
project's issues. Each project keeps its own `.issues/` directory under
version control; one global `issues` CLI works inside any project and, given
directories to crawl, across all of them.

Built for a human and an agent sharing the same list: the human files brief
requests, the agent fleshes them out, implements them, and hands them back
for review.

## Install

With Homebrew:

```sh
brew install kirahowe/tap/issues
```

That pulls in [babashka](https://babashka.org) 1.12.0 or later, the only
runtime dependency. The agent skill in `skills/issues/` is installed under
`$(brew --prefix)/share/issues/skills`. Link or copy it into your agent's
skills directory.

From a checkout, with babashka and [bbin](https://github.com/babashka/bbin):

```sh
bb install          # runs `bbin install .`, publishing `issues` on your PATH
```

`issues version` prints the installed version.

## Quick start

```sh
cd ~/code/projects/myproject
issues init                          # creates .issues/ (id defaults to the dir name)
issues add "Support age as a backend" # files an inbox request, one EDN file
issues add "Add X" --body-file x.md   # also writes the details; `-` reads stdin
issues add "Add X" --ac "Does A" --ac "Does B"   # details from criteria alone
issues ac add 1 "Does C"             # add a criterion; `ac 1` lists them, numbered
issues ac check 1 1 --receipt "bb test passed"   # tick criterion 1 with its receipt
issues list                          # open issues, sorted by lifecycle then priority
issues next                          # highest-priority unblocked ready issue
issues start 1 && issues review 1    # move it along; `done`, `drop`, `block`, `unblock` too
issues show 1                        # metadata plus the details file, if any
issues list --by-tag                 # one section per tag, for streams of work
issues tags                          # each tag with its open issue count
issues ui                            # browser board of every project at or below here
issues prime                         # session briefing: where you are, what's in progress, what's next
```

Across projects (crawls `~/code/projects` two levels deep unless configured):

```sh
issues projects          # discovered projects, plus VCS roots that could become one
issues attention         # what needs Kira (review) and Claude (inbox, ready)
issues tui               # review inbox: approve, request changes, or reject
issues approve 12 --note "ship it"   # the same verdicts, one at a time: approve, changes, reject
issues list --all        # every open issue everywhere; --project <id> narrows
issues doctor --all      # every problem; exit 2 when any is an error
issues snapshot --json   # the whole cross-project data value
```

A stream of work such as observability or evals is a tag. An issue's
effective tags are its own plus those of any issue in the same project that
lists it in `:parts` (one level, not recursive), so tagging an epic is enough
to group its parts. `list --by-tag` and the board's tag view put an issue
with several effective tags in each group and issues with none last under
`(untagged)`; `list --tag` matches effective tags too.

Every command takes `--json` or `--edn`. `issues ui` serves a read-only
board on 127.0.0.1 (columns per status, one page per issue with its details
rendered) and re-reads `.issues/` on every request, so CLI edits show up on
refresh. `?group=tag` (the "by tag" link in the header) lays the board out as
one swimlane per tag, each with the status columns. An epic's card shows a
`3/5` progress badge and a part's card links back to its epic (`↑ #12`). An
epic's page lists its parts with their live status, and `?epic=12` (the
"view parts on board" link, which also sets `?project=`, since ids repeat
across projects) narrows the board to those parts. By default
it shows every project at or below the current directory (starting from
the enclosing project's root when run inside one), nested projects
included, crawling as deep as the configured `:max-depth`. `--local`
narrows to the one project at or above the directory, `--project <id>`
picks a discovered project, and `--all` spans every configured root.

`issues tui` opens a terminal inbox of everything in `review` across the
configured roots, or one project's with `--project <id>`, with each issue's
receipted criteria count (`3/4!` when something is unchecked or has no
receipt). Issues are grouped under their tag, with an issue in several groups
listed once, under the first by name. An epic's row carries its `[3/5]`
progress, and its detail view lists the parts with their status (a part
shows the epic it belongs to), even when those are not in review. Open an
issue to read its details, then press `a` to approve it (`done`), `c` to
request changes (back to `ready`, where `next` and the agent pick it up
again) or
`r` to reject it (`dropped`). Each verdict asks for a note: optional for
approve and reject, required for changes. A note goes into the details
file as a dated line under `## Log`, such as `- 2026-10-19 changes
requested: cover the empty case`. `e` opens the details in `$EDITOR` when
the note needs more than one line. On quitting, it prints the verdicts you
gave.

`issues approve`, `issues changes` and `issues reject` give the same
verdicts from the command line, for a program such as overview that has
no terminal to hand over. Each takes the issue's id and `--note <text>`,
which `changes` requires. Unlike the inbox, they accept an issue in any
status.

## How it works

**Source of truth is the project.** `.issues/12-add-age-backend.edn` holds the
metadata; an optional `12-add-age-backend.md` next to it holds the prose
(context, acceptance criteria, plan). Ids are per-project integers, never
zero-padded; the number in the file name is authoritative and the slug is
cosmetic. Cross-project references look like `secrets#12`.

```clojure
{:id 12
 :title "Add age encryption backend"
 :status :inbox          ; inbox | ready | in-progress | review | blocked | done | dropped
 :type :feature          ; feature | bug | chore | idea
 :priority :p2           ; p0 .. p3
 :created "2026-09-01"
 :updated "2026-09-01"
 :tags #{"crypto"}
 :blocked-by #{}         ; ids in this project
 :parts #{}              ; ids in this project; any parts make this an epic (key absent until set)
 :related #{}            ; "project#id" strings
 :details "12-add-age-backend.md"}
```

The lifecycle is `inbox` (raw request) → `ready` (fleshed out) →
`in-progress` → `review` (implemented, awaiting the human) → `done`, with
`blocked` and `dropped` on the side. An issue reaches `review` only once every
item under its details' `## Acceptance criteria` is checked off with at
least one nested `- Receipt:` line, the evidence for the claim (a command
and its result, a commit, a test). `issues ac check <id> <n> --receipt
<evidence>` ticks a criterion and writes its receipt lines (`ac uncheck`
undoes it, keeping the receipts; `ac add` appends a criterion). They edit
only that section and refuse a details file with structure errors.
`issues review` lists what's missing,
and `--force` skips the check. `set status ready` and `start` likewise refuse
an issue with no criteria listed (`--force` skips that too); an `inbox`
request may still have none. `doctor` errors on a repeated Context, Acceptance
criteria, Plan or Log section (`duplicate-section`) and on a checklist item
with a receipt outside the criteria section (`criteria-outside-section`), and
warns on a ready or in-progress issue with no criteria (`no-criteria`) or
sections out of order (`section-order`). Issue edits ride along with the code in
the same commits, so an issue's history is the repo's history.

**Epics.** An issue with a non-empty `:parts` set is an epic: there is no
separate type or status. Parts are ids of issues in the same project, and the
list lives on the epic, so one file holds it. Set it with
`issues set 12 parts 3,4,5` (this replaces the list; `''` clears it).
`issues show 12` lists the parts with their live status and a line like
`parts       6/15 done`; dropped parts are left out of the total. On a part,
`show` names its epics. `show --json` adds `parts-detail`, `progress` and
`epics`. `issues list --epic 12` lists only the open parts of epic 12, and
takes `--closed` or `--status` like any list. `issues review 12` refuses
while any part is open, and `--force` skips that, as it does for criteria.
`doctor` reports a part id with no issue (`dangling-part`) and epics that
contain each other (`part-cycle`) as errors, and warns when an epic is in
review or done with a part still open (`epic-open-parts`).

`.issues/README.md` is generated (first line is a marker) so GitHub renders an
index; the tool never overwrites a README it did not write. An epic's row
there carries its progress after the title, as in `Evals (3/5)`.

**Working copies share one view.** A project checked out more than once,
as jj workspaces or git worktrees, has an `.issues/` in every copy, and a
status change in one copy would stay invisible to the others until it
lands. Every command reads each issue's live state instead. Trunk (the
local `main`, `master` or `trunk` bookmark or branch) is the baseline. A
copy has changed an issue when its file on disk, edn or details, differs
from the version at the commit where that copy forked from trunk.
Uncommitted edits count, and a copy that is only behind trunk has changed
nothing. So `issues list` in the root shows an issue an agent started in
workspace `p2` as `in-progress@p2`, and an agent in an old workspace sees
trunk's statuses rather than its own outdated files.

Writes follow the same rule: a command that changes an issue writes the
copy holding its live state. Approving from the root an issue in review in
`p2` writes `p2`'s file and details log, so the verdict lands with the
work. When two copies changed one issue differently, `doctor` reports it
and edits are refused until `--here`, which writes the copy you're in.
`doctor` also warns about an issue whose state has sat for a week in a
workspace that hasn't landed.

`start` refuses an issue another copy holds, or one already in progress;
`--force` takes it over into this copy. `next` skips issues held
elsewhere. `add` picks an id above every id in any copy, so two workspaces
seldom file the same number. When they do, `doctor` reports an id
collision, and `issues renumber <id>`, run in the copy whose issue should
move, gives it a free id and updates the references that can only mean
it.

None of this writes anything to find out: jj runs with
`--ignore-working-copy`, so no workspace is snapshotted. A project with a
single checkout reads as before.

**The control plane is derived, never authoritative.** It crawls the
configured roots for directories containing `.issues/`, stops descending once
it finds one (so jj workspace copies under `<project>/workspaces/` never
double-count), and dedupes by project id with the shortest path winning.
Nothing is cached in v0; a few dozen projects parse in well under a second.

Config lives at `~/.config/issues/config.edn` (or `$ISSUES_CONFIG`):

```clojure
{:roots ["~/code/projects" "~/code/seeq"]
 :max-depth 2
 :skip-dirs #{"workspaces" "node_modules" "target" ".git" ".jj"}}
```

**The intelligence layer is a seam, not a feature yet.** `issues analyze`
runs every analyzer in `issues.analyze` over the snapshot and saves the
insights under `~/.local/share/issues/`; `issues insights` shows them. By
default it runs one analyzer, which flags near-duplicate titles across
projects. `issues analyze --all --kind llm-clusters` sends every open issue,
details included, to Claude (Opus 5.5 unless `--model` names another) and
saves the duplicates and thematic clusters it finds. That one is a paid API
call, so it only runs when named. It reads `ANTHROPIC_API_KEY`, then
`ANTHROPIC_AUTH_TOKEN`, then an `ant auth login` profile, and prints the
token count and rough cost to stderr.

## Development

```sh
bb test             # bb-native clojure.test; `bb test issues.store-test` for one ns
bb lint             # clj-kondo (needs a JDK)
bb fmt              # cljfmt (needs a JDK)
bb ci               # fmt:check, lint, test
bb issues <args>    # run the CLI from source
```

Namespaces, bottom up: `issue` (pure parse/render/validate), `store` (one
`.issues/` dir), `project` (locate, init, read), `config`, `discover`
(crawl), `snapshot` (everything as one value), `query`, `render`, `analyze`,
`workspace` (live state across working copies),
`markdown` and `ui` (the local board), `review` and `tui` (the review
inbox), `cli`. This repo tracks its own
follow-ups in `.issues/`.
