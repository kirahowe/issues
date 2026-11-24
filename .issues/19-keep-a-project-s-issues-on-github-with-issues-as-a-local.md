# Let a project keep its issues on GitHub instead of in .issues

## Context

Committed `.issues/` files suit most projects. They don't suit a project
whose users install the repo itself because it has no separate release
artifact, such as an Emacs package installed with `package-vc`: every
user gets the tracker along with the code. Projects like that may want
their issues on GitHub. Pumice is the first. Its
`.issues/` is now listed in `.git/info/exclude`, so the files exist only
in one checkout on one laptop, with no history and no backup.

Kira's decisions (2026-11-24 and 25):

- GitHub as the store is optional, chosen per project. Files in `.issues/`
  stay the default, and projects that use them see no change.
- A project has exactly one source of truth. A GitHub-backed project has
  its issues on GitHub and nowhere else that counts. Nothing reconciles
  two copies: no sync that merges local edits with remote ones, and no
  rule for which side wins.
- No local cache. Every read calls GitHub, until reads are slow enough
  to need one.
- The issue body holds what the details Markdown holds today. `done`
  closes the issue as completed, `dropped` closes it as not planned.
- Labels work as they are. A project's config says which labels mean a
  type, a priority or a status, and every other label is a tag, so an
  existing repo's labels keep their names. The defaults cover GitHub's
  own labels (`bug` is type bug, `enhancement` is type feature).
- `blocked-by` and `related` are first-class fields of an issue in every
  backend. Commands get and set them as fields and never find them by
  reading prose. On GitHub, `blocked-by` uses GitHub's own issue
  dependencies (the `dependencies/blocked_by` API).
- On GitHub, `related` is a visible line in the body, such as
  `Related: #12 #14`, written with GitHub numbers so GitHub links them.
  The backend reads and writes that line as the field, so editing it on
  GitHub changes the field. A ref to another GitHub-backed project is
  written `owner/repo#n`, which GitHub also links. A ref to a file-backed
  project has nothing on GitHub to link to and stays plain, as in
  `secrets#4`.
- Every issue is stored there, inbox included.

So this is a second storage backend, not a sync. Most storage goes through
`src/issues/store.clj` (read, create, update, details), which is the seam.
GitHub is the second backend, not the last: Kira expects a real database
might make sense someday (issues#20), so the seam shouldn't assume
GitHub.
The view across workspaces in `workspace.clj` compares each copy with
trunk; a GitHub-backed project has no trunk version to compare, and every
workspace already sees the same issues because they all read GitHub.

Agents edit details files directly today, which a GitHub-backed project
can't allow, because an edit to a cached file would be a second copy.
Editing needs a path that writes to GitHub: edit a scratch copy, then
send it as one write. If the issue changed on GitHub after the copy was
read, the write is refused and the editor rereads. Nothing is merged.

Pumice's two issues, pumice#1 and pumice#2, are the first data to move.
kirahowe/pumice has no issues or pull requests yet, so they can become
GitHub #1 and #2.

## Acceptance criteria

- [ ] A project opts in through `project.edn`, for example
  `{:id "pumice" :github "kirahowe/pumice"}`. A project without it behaves
  exactly as now, and the existing test suite passes unchanged.
- [ ] Commands reach storage through one backend interface, with files
  and GitHub as its two implementations. Nothing outside the GitHub
  implementation calls `gh` or knows about labels.
- [ ] In a GitHub-backed project, every command that reads issues (`list`,
  `show`, `next`, `inbox`, `snapshot`, `attention`, `doctor`) reads them
  from GitHub, with no local copy. Pull requests are left out.
- [ ] Every command that changes an issue (`add`, `set`, `start`,
  `review`, `done`, `drop`, `block`, `approve` and the rest) writes it
  to GitHub and nowhere else.
- [ ] A write made from a stale read is refused with a message saying the
  issue changed on GitHub. No command merges two versions.
- [ ] Details can be edited and saved back to the issue body through a
  command, with the same stale-write refusal.
- [ ] `issues add` creates the GitHub issue, and the local id is the
  GitHub number, so `pumice#3` and GitHub #3 are the same issue.
- [ ] Which labels mean which type, priority and status is set per
  project in `project.edn`, with defaults that read GitHub's `bug` and
  `enhancement` as types. Any other label reads back as a tag under its
  own name, and writing the issue leaves it unchanged.
- [ ] A write that needs a label the repo doesn't have yet creates it.
- [ ] `blocked-by` reads from and writes to GitHub's issue dependencies,
  so a dependency added in GitHub's web UI shows in `issues show`, and
  one added with `issues block` shows on GitHub.
- [ ] `related` reads from and writes to a `Related:` line in the body.
  Same-repo refs are `#n`, refs to other GitHub-backed projects are
  `owner/repo#n`, and refs to file-backed projects stay `project#id`. An
  issue with no related refs has no such line.
- [ ] `review` still checks acceptance criteria and receipts, reading them
  from the issue body.
- [ ] It uses the `gh` CLI for authentication and API calls, and fails
  with a clear message when `gh` is missing or not logged in.
- [ ] Tests run against a fake `gh`, so the suite needs no network.
- [ ] Pumice's #1 and #2 move to GitHub with their titles, bodies and
  metadata intact, and pumice's `project.edn` switches it over.
- [ ] The README and the issues skill document GitHub-backed projects,
  including that agents edit details through the command and not the
  cached file.

## Open questions for Kira

None.

## Plan

## Log

- 2026-11-24: Filed from pumice, whose `.issues/` is now ignored there and
  holds pumice#1 and pumice#2 until this lands.
- 2026-11-25: Kira clarified that GitHub storage is optional per project
  and that a project has exactly one source of truth. Rewritten from a
  two-way sync into a second storage backend.
- 2026-11-25: Kira settled the open questions. No cache, configurable
  labels that pass through as they are, and `blocked-by` and `related`
  as fields. Only where `related` lives on GitHub is still open.
- 2026-11-25: Kira chose a visible `Related: #n` line in the body, so
  GitHub links the refs. No open questions left.
