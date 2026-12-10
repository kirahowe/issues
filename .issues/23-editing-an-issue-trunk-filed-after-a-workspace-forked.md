# Editing an issue trunk filed after a workspace forked reports a false id collision

## Context

Found in the pre-release review of 0.1.0. The fork commit has no file for
an issue that trunk filed after a workspace forked. Writing to that issue
from the workspace (`set`, `start`) copies trunk's files in, then edits
them. `workspace/resolve-ids` then treats the workspace's copy as a new
issue, and because its content differs from trunk's, it gets classified as
a collision with trunk.

From then on `doctor` reports `id-collision ... run issues renumber N in
<ws>` and exits 2 in every copy. Further edits are refused with a
misleading "changed differently" message. Following the renumber advice
would split one issue into two.

This is the normal agent workflow: a workspace forked yesterday picks up
an issue filed today. issues#22 looks like the same cause.

Reproduced in a throwaway jj repo with two workspaces: trunk files #6,
then `issues set 6 priority p1` in the older workspace, then `doctor` in
any copy.

## Acceptance criteria

- [x] A workspace that edits an issue trunk filed after the fork sees it
  as the same issue, not a collision, and `doctor` stays clean.
  - Receipt: `resolve-ids` in src/issues/workspace.clj only counts a new file as colliding with trunk when its edn file name differs from trunk's
  - Receipt: in the reviewer's jj sandbox (jr, jr-ws1, jr-ws2), `doctor` went from `error jr#6 id-collision` to 0 errors in every copy, and `show 6` reports jr-ws2 holding the issue
- [x] A regression test covers the trunk-filed-after-fork edit.
  - Receipt: `editing-an-issue-trunk-filed-after-the-fork-is-a-change` in test/issues/workspace_test.clj fails without the fix (2 failures) and passes with it; `bb ci` passed, 199 tests, 0 failures, lint 0 warnings
- [x] issues#22 is checked against the fix and closed or kept with a reason.
  - Receipt: #22's first criterion is met (`an-issue-from-a-shared-branch-is-one-issue`). Its second, an inherited unchanged issue counting as a change, needs a per-copy baseline and stays open in #22

## Log

- 2026-12-10: Fixed by identifying an issue by its edn file name in `resolve-ids`. Ids and slugs are fixed at filing, and `set title` does not rename the file. Limitation: a copy that files a new issue whose title slugs to exactly trunk's file name for the same id is treated as a change to trunk's issue, not a collision. `add` picks ids above every copy and trunk, so that needs a race plus an identical title.
