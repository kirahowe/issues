# renumber command to resolve duplicate ids after a workspace lands

## Context

Ids are allocated as one past the highest in the local `.issues/`, so
two workspaces filing at once can hand out the same number. Once both
land, one directory holds two files with that id.

## Acceptance criteria

- [x] `add` avoids ids that other working copies already use.
  - Receipt: `add-skips-ids-other-copies-use` in
    test/issues/workspace_cli_test.clj; the floor comes from
    `workspace/max-id` in `cmd-add`, commit ktrkqpok
- [x] `doctor` reports two copies using one id for different issues.
  - Receipt: `id-collision` problems;
    `a-new-issue-reusing-trunks-id-collides` and
    `two-workspaces-filing-the-same-id-collide` in
    test/issues/workspace_test.clj
- [x] `issues renumber <id>` gives the issue a free id, renames its edn
      and details files, and moves references that can only mean it.
  - Receipt: `renumber-resolves-a-collision` (blocked-by moved from 2 to
    3, collision gone from doctor); `bb test` ran 170 tests, 0 failures
- [x] With two files sharing an id in one directory, renumber asks which
      and does not guess at references.
  - Receipt: `renumber-asks-which-file-when-one-copy-has-two`
- [x] renumber refuses to move trunk's own issue unless forced.
  - Receipt: the "main's 2 is trunk's" case in
    `renumber-resolves-a-collision`

## Log

- 2026-11-19 Built with workspace-aware ids (#16). References move only
  in issues the renumbering copy changed, or everywhere in a lone
  checkout; the rest are listed for a person to check.
- 2026-12-10 approved: Approved; the false id collision after a late fork is tracked in #23
