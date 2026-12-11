# Changelog

## Unreleased

- `ac <id>` lists an issue's acceptance criteria, numbered. `ac add`,
  `ac check <id> <n> --receipt <evidence>` (repeatable) and `ac uncheck`
  edit only the criteria section, and refuse a details file with structure
  errors (#5). `uncheck` keeps the receipts.
- `add --body-file <file|->` writes and links the details file in the same
  command, adding the title and any missing standard section. It refuses a
  duplicate section, a `#` heading, or text before the first `##`, and
  files nothing. `add --ac <text>` (repeatable) adds acceptance criteria,
  alone or with a body.
- `details` prints the section outline to stderr; stdout is still the path.
- `set <id> status ready` and `start` refuse an issue with no acceptance
  criteria; `--force` skips that. Inbox issues may still have none.
- `doctor` reports `duplicate-section` and `criteria-outside-section` as
  errors, and `no-criteria` and `section-order` as warnings.
- `review` reports a second `## Acceptance criteria` section instead of
  "no acceptance criteria listed" (#2).

## 0.1.0 (2026-12-10)

The first tagged release, for installing through `kirahowe/tap`. Early
software: the `.issues/` file format and the `--json`/`--edn` output may
still change between 0.x releases.

What's in it:

- Per-project issues as EDN plus optional Markdown details under
  `.issues/`, with a generated `README.md` index.
- Lifecycle commands (`start`, `review`, `done`, `drop`, `block`), and a
  review gate that needs every acceptance criterion checked with a receipt.
- Verdicts from `approve`, `changes` and `reject`, or from the `tui` review
  inbox.
- Working copies: every command reads each issue's live state across jj
  workspaces and git worktrees, `renumber` resolves duplicate ids, and
  `prime` gives a session briefing.
- Epics through a `:parts` field, and grouping by tag in `list --by-tag`,
  `tags`, the board and the review inbox.
- Cross-project commands (`projects`, `status`, `attention`, `snapshot`,
  `analyze`) and a local browser board (`ui`).
- `issues version`.

Known problems, tracked in this repo's `.issues/`:

- Concurrent writes can lose changes or allocate the same id, and a status
  change on a malformed file can overwrite it (#8).
- When two copies sit on a branch above trunk, a copy that left an issue
  from that branch unchanged still counts as changing it. A change in the
  other copy then shows as a workspace conflict (#22).
- A squash- or rebase-merged worktree keeps holding its issues (#24).
- `start --force` doesn't fully move an issue to the taking copy (#25).
- `doctor`, help output and error reporting have known gaps (#9, #10), as
  do details paths and Markdown links (#11).
- `attention` uses the keys `kira` and `claude` for the human and agent
  roles. They will be renamed before a public alpha (#12).

No JVM library API is supported yet. `deps.edn` exists for tooling.
