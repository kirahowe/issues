---
name: issues
description: Use the local issues CLI to file, triage, prioritize, and track work in projects with .issues/ directories, or survey issues across personal projects. Use when the user mentions this tracker, references a local project#id, asks what to work on next, or starts or finishes work tied to a local issue. Does not replace GitHub, Linear, or another explicitly chosen tracker.
---

# issues

Use the project's `.issues/` files as the source of truth. The global CLI
provides local workflows and a derived view across projects; it does not
sync with a remote issue service. Follow the project's own work and VCS
conventions. Reading the backlog does not authorize implementing it.

## Locate the tool and scope

- Use `issues` on PATH. If unavailable, a known checkout of this tool can run
  `bb --config /path/to/issues/bb.edn issues --dir /path/to/target ...`.
  Babashka 1.12.0+ is required. Do not assume the current project has a
  `bb issues` task. If neither route is available, report the missing CLI;
  install it only when setup is part of the request.
- For project work, use the working directory or explicit
  `--dir /path/to/project` (`-C`). Local resolution walks upward to the nearest
  `.issues/`; check that it belongs to the intended project.
- `--project <id>` resolves through discovery and overrides `--dir`. In a
  worktree or jj workspace, run commands from that copy or point `--dir`
  at it; see "Working copies" below.
  Use `issues projects --json` to resolve an unfamiliar project id or path.
- Issue commands take a numeric id. Translate `secrets#12` into
  `issues --project secrets show 12 --json`; do not pass the full reference
  as the positional id. Use `project#id` in cross-project reports.
- If adopting a new project is requested, run
  `issues --dir /path/to/project init --id stable-project-id` at its root.
  This creates `.issues/` and pins its id when `project.edn` is absent.
  Reading a project or using this skill alone is not a request to adopt it.

## Read only what the task needs

Prefer `--json` or `--edn` for structured reads. Output is the command's
data itself, without an exit/kind/data envelope. `list` and `inbox` return
an `issues` array (`list --by-tag` returns `groups` instead); `next` returns an `issue` object or null; `show` returns
the issue with `details-text`. Check exit status and stderr as well as stdout.
For `add`, put `--json`/`--edn` before the command: flags after the title
are reparsed for creation but do not select the output format in this version.

| Need | Command |
| --- | --- |
| Briefing at the start of a session | `issues prime` |
| Work already underway or waiting locally | `issues list --json` |
| Raw requests to flesh out | `issues inbox --json` |
| Next actionable ready item | `issues next --json` |
| One issue including its prose | `issues show 12 --json` |
| Cross-project overview of attention | `issues attention --json` |
| Attention for a discovered project | `issues attention --project secrets --json` |
| Open work across projects | `issues list --all --json` |
| Open work grouped by stream of work | `issues list --by-tag --json` |
| Which tags have open work | `issues tags --json` |

For a named task, inspect its issue directly. For an open-ended local work
session, inspect the local list before selecting work. Use global queries
when the user asks across projects. Fetch details only for relevant issues;
reserve `snapshot --with-details` for a task that needs the full corpus.

`attention` is global by default even inside a project; `--dir` does not
make it local. Its literal keys are `kira` (human review), `claude` (agent
triage: inbox and ready), and `blocked`. These are roles even when the agent
is Codex. It omits in-progress work, and its ready bucket is not filtered
for dependencies. `next` is the actionable-work selector.

## File, clarify, implement, hand back

1. **File or reuse.** Check relevant existing issues before adding a duplicate.
   Use `issues --json add 'Support age as a backend' --type feature -p p2`.
   New issues default to inbox, feature, p2. Keep the user's intent in the
   title and use the returned id; do not predict ids from a cached list.
   File the details in the same command. With a document, write the
   sections without the `# Title` line and pass it as
   `issues add 'Title' --body-file f.md` (`-` reads stdin). The CLI adds
   the title and any of Context, Acceptance criteria, Plan and Log you
   left out, and refuses a body with a duplicate section, a `#` heading,
   or text before the first `##`, filing nothing. For a quick filing use
   `--ac 'criterion'`, repeated, with or without `--body-file`. Later,
   `issues ac add 12 'criterion'` appends one to an existing issue.
   Record follow-ups when they are part of the requested tracking workflow;
   do not expand the implementation scope to tackle them automatically.
2. **Clarify.** Read `show`. If the issue has no details file, or you are
   refining one, use `issues details 12` to create/link it and obtain its
   path (the last line of stdout; the section outline goes to stderr).
   Edit that Markdown in place, preserving existing context and the
   sections already there. This is the fallback for issues filed without
   `--body-file` or `--ac`. Add criteria with `issues ac add 12 'text'`
   rather than by hand; it creates the details file if there is none.
   Use Context, Acceptance criteria, Plan, and Log as useful; record
   concrete success conditions and unresolved decisions.
   Write each acceptance criterion as a `- [ ]` item that a receipt can
   later prove, since `review` checks them.
   Prefer this to `issues edit`, which launches an interactive editor.
   Set justified metadata with `issues set 12 type bug`,
   `issues set 12 priority p1`, or `issues set 12 tags 'cli,ux'`.
   Write the criteria before you move the issue on: `issues set 12 status
   ready` and `issues start 12` refuse an issue with no acceptance criteria
   (an inbox request may have none). Pass `--force` only when the user has
   agreed.
   Put every criterion in the one `## Acceptance criteria` section the
   template already has. Do not append a second section, and keep
   checklist items with receipts out of Plan and Log. `doctor` reports a
   duplicate section and stray criteria as errors, and ready or
   in-progress issues with no criteria as `no-criteria` warnings.
   Move to `ready` with `issues set 12 status ready` when sufficiently clear.
3. **Implement authorized work.** Inspect the selected issue and its blockers,
   then `issues start 12`. `next` only recommends; it does not claim work.
   `start` refuses an issue another working copy holds, or one already in
   progress, and says where. Do not override it with `--force` unless the
   user asks you to take that work over. Other status commands do not
   check ownership. Match the actual state, and do not reset an already
   active issue unnecessarily.
   A ready issue may be one the user sent back from review: read the last
   `changes requested:` line in its details `## Log` and address it.

   `in-progress` means a session is working on the issue now. The user
   watches those issues as the work underway, each with the sessions on
   it, and has to look into any that nobody is on.

   - Start an issue when you begin work on it, or when you hand it to a
     subagent you are running. Do not start issues to mark a plan: after
     filing a batch, leave the ones you are not working on yet in `inbox`
     or `ready`.
   - Do not move an issue to in-progress to record that part of it was
     built earlier. With nobody on it, it is `ready`, and its Log says
     how far it got.
   - Do not leave an issue in progress once you are done with it for the
     session. Use `issues review 12` when it is built and verified,
     `issues block 12 --on 7` when it waits on another issue, and
     otherwise `issues set 12 status ready` with a Log line on what is
     left.
   - Run the start as a plain command, `issues start 12` or
     `issues --dir /path/to/project start 12`. overview reads it from the
     session's transcript to show which session is on which issue, and a
     shell variable or function around `issues` can hide it.
4. **Verify and hand back.** Check off each acceptance criterion you met
   with its evidence: `issues ac 12` lists them, numbered, and
   `issues ac check 12 1 --receipt 'bb test issues.cli-test passed, 23 tests'`
   ticks criterion 1 and writes the receipt line. Repeat `--receipt` for
   more evidence. `issues ac uncheck 12 1` unticks it and keeps its
   receipts. A receipt is something the user can check without redoing the
   work: the command you ran and what it reported, a commit id, a test
   name, or a `file:line`. Leave a criterion unchecked rather than check it
   without a receipt.

   `ac` refuses, and writes nothing, when the details have a duplicate
   section; fix that by hand first. Editing the Markdown yourself still
   works, and is the fallback: tick the box and add nested `- Receipt:`
   lines. For example:

   ```markdown
   - [x] Rejects an empty title
     - Receipt: `bb test issues.cli-test` passed, 23 tests, 0 failures
     - Receipt: the check in `cmd-add`, src/issues/cli.clj, commit abc1234
   - [ ] Works on Windows
   ```

   Add results and remaining limitations to the Log, then run
   `issues doctor --json` for the target project and resolve problems the
   work introduced. `issues review 12` refuses while the details have a
   duplicate section or a stray criterion, or while any criterion is
   unchecked, lacks a receipt, or there are no criteria at all, and lists
   the gaps. Fix them; use `--force` only when the user has agreed to a
   partial hand-off, and say in the Log what is missing and why. Keep
   issue changes with the code they describe when committing, following
   local VCS rules.

   Human acceptance is the normal boundary for `done`; use `issues done 12`
   when the user accepts or explicitly requests closure. The user may give
   verdicts in `issues tui`, which moves an issue to done, back to ready,
   or to dropped and logs any note in its details. It needs a terminal; do
   not run it yourself. Use `drop` for intentionally abandoned work within
   the request, with a reason in the details.

Metadata changes through `set` and lifecycle commands bump `updated` and
regenerate the index. Creating/editing details alone does not bump `updated`.
Do not invent a metadata change solely to refresh the date.

## Working copies

When a project has several working copies (jj workspaces, git worktrees),
every command sees each issue's live state: trunk's version, or the
version in a copy that changed it since forking from trunk. A command that
changes an issue writes the copy holding that state, which may be another
workspace's directory, and prints a warning naming it. Agents need no
special handling: run commands from your own copy and commit its issue
files with your work.

- A status shown as `in-progress@p2` lives in workspace `p2`; JSON output
  carries `workspace`. `next` skips such issues.
- `issues prime` names the copy you are in and what is in progress where.
- `doctor` reports `workspace-conflict` when two copies changed one issue
  differently. Edits to it are refused until the copies agree; bring your
  copy in line rather than passing `--here`, which writes your copy anyway.
- `doctor` reports `id-collision` when two copies filed different issues
  under one id. Run `issues renumber <id>` in the copy whose issue is not
  on trunk yet. It picks a free id, renames the files, and moves
  references in issues that copy changed. Check any issues it lists as
  ambiguous.
- `quiet-workspace` warns that an issue's state has sat for a week in a
  workspace that has not landed.

## Epics

An issue with a non-empty `parts` set is an epic; parts are ids of issues in
the same project. The list lives on the epic, and only the user or triage
adds a part. `issues set 12 parts 3,4,5` replaces the list (`''` clears it).
A single bare number fails the same way as for `blocked-by`, below.

- `issues show 12` lists the parts with live status and `done/total`
  progress; on a part it shows `part of` the epic. JSON adds
  `parts-detail`, `progress` and `epics`.
- `issues list --epic 12` lists the epic's open parts; add `--closed` or
  `--status` to see finished ones.
- `issues review 12` refuses while any part is open, and lists them.
  `--force` skips it.
- The board (`issues ui`) badges an epic with `done/total`, links a part to its
  epic, and `?epic=12` narrows it to that epic's parts. The review inbox in
  `issues tui` shows the same progress and parts.
- `doctor` errors on `dangling-part` and `part-cycle`, and warns on
  `epic-open-parts` (an epic in review or done with an open part).

## Dependencies and data integrity

- `issues block 12 --on 7` adds a same-project dependency and sets status to
  `blocked`. It verifies the target exists and rejects self-blocking.
- `issues unblock 12 --on 7` removes that edge. Bare `unblock 12` clears
  **all** blockers. A blocked issue becomes ready only when the remaining
  dependency set is empty; inspect remaining dependencies before clearing.
- Closing a blocker does not change the dependent's status. `next` considers
  only ready issues and rejects those with open blockers. Done/dropped
  blockers do not block; missing blockers also do not block, but are doctor
  errors. Reconcile explicit blocked status when work becomes actionable.
- `set` on `tags`, `blocked-by`, or `related` **replaces** the whole set from
  comma-separated input; `''` clears it. Read and merge existing values when
  adding entries. Prefer `block`/`unblock` for dependency changes:
  `set blocked-by` does not update status or verify referenced issues exist.
- `issues set 12 related 6` links this project's #6, stored as `project#6`.
  Cross-project links use `issues set 12 related 'other-project#3'`. They
  are informational, one-way links, not cross-project blockers. If work
  depends on another project, record that reason in details and explicitly
  set status to blocked until resolved.
- Use the CLI for metadata. The filename's numeric id is authoritative;
  slugs are cosmetic. Do not hand-edit `updated` or the generated
  `.issues/README.md`. `issues index` refreshes the index and refuses to
  overwrite a handwritten README; preserve that file.
- Doctor exits 2 for errors, 0 for no errors (warnings can remain). Exit 1
  generally means a command/config/input failure. Diagnostics use stderr,
  but a nonzero process can exit without flushing it. If doctor output is
  empty, inspect `show`/`list` issue `problems`, or `snapshot` project
  `problems`. Doctor diagnoses rather than repairs; avoid unrelated cleanup.

For discovery/configuration, advanced queries, analysis, and the browser
board, read [references/control-plane.md](references/control-plane.md).
