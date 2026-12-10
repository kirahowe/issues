# doctor flags an id collision for one issue filed on a shared branch above trunk

## Context

Seen on 2026-12-09. issues#21 was filed in commit 7013201, which sits on the
epics-and-streams line above `main`. The `loose` workspace still has it in
inbox and `default` moved it to review. `issues doctor` then reported:

    issues#21 names different issues in default, loose; run `issues renumber 21`
    in all but one of them

Both copies are the same issue from the same commit; only `:status` and
`:updated` differ. Renumbering either one would be wrong. Before that, every
edit to #21 in `default` was refused as "changed differently in default and
here-split and loose" until `--here`.

The classification in `workspace.clj` marks an owner `:new?` when the issue is
missing from its copy's fork point with trunk. An issue filed on a branch
every workspace shares is missing from all of those fork points, so each copy
looks like it filed a brand-new issue under that id, and any difference in
content reads as a collision.

## Acceptance criteria

- [x] Two workspaces that inherited the same not-yet-on-trunk issue and changed
  it differently get a workspace conflict, not an id collision
  - Receipt: `an-issue-from-a-shared-branch-is-one-issue` in test/issues/workspace_test.clj, with the #23 fix to `resolve-ids`
- [ ] A workspace that inherited such an issue unchanged is not counted as
  having changed it

## Log

- 2026-12-09: filed while closing out #18 and #21.
- 2026-12-10: The #23 fix covers the first criterion. The second needs each copy compared against the history it shares with the other copies, not just its fork from trunk, so an inherited issue it left alone does not count as changed. Until then that case is a conflict warning, not a doctor error. Moved to ready.
