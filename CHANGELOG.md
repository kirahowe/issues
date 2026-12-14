# Changelog

## 0.2.0 (2026-12-23)

Acceptance criteria are now written when an issue is filed or shaped,
and edited through the CLI rather than by hand.

- `ac <id>` lists an issue's acceptance criteria, numbered. `ac add`,
  `ac check <id> <n> --receipt <evidence>` (repeatable) and `ac uncheck`
  edit only the criteria section, and refuse a details file with
  structure errors. `uncheck` keeps the receipts.
- `add --body-file <file|->` writes and links the details file in the same
  command, adding the title and any missing standard section. It refuses a
  duplicate section, a `#` heading, or text before the first `##`, and
  files nothing. `add --ac <text>` (repeatable) adds acceptance criteria,
  alone or with a body.
- `details` prints the section outline to stderr; stdout is still the path.
- `review` reports a second `## Acceptance criteria` section by name,
  instead of "no acceptance criteria listed". When it refuses over
  unchecked criteria, it points to `ac check`.
- Headings and checklists inside code fences are example text, not
  sections or criteria.
- `analyze --kind llm-clusters` finds duplicate and related issues with
  Claude. It's opt-in and stays out of `analyze`'s default run, because
  it sends every open issue, details included, to the Anthropic API and
  costs money. It uses `ANTHROPIC_API_KEY`, `ANTHROPIC_AUTH_TOKEN` or an
  `ant auth login` profile, in that order.

Upgrading from 0.1.0:

- `set <id> status ready`, `set <id> status in-progress` and `start` refuse
  an issue with no acceptance criteria. `--force` skips the check. Inbox
  issues may still have none.
- `doctor` now checks the details of every open issue. A repeated Context,
  Acceptance criteria, Plan or Log section (`duplicate-section`) and a
  receipted checklist item outside the criteria section
  (`criteria-outside-section`) are errors, so `doctor` exits 2 on details
  files that passed under 0.1.0, and `review` refuses them. Ready and
  in-progress issues with no criteria (`no-criteria`) and sections out of
  order (`section-order`) are warnings.

The known problems listed for 0.1.0 are still open.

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
