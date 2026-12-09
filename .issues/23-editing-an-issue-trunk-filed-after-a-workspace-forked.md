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

- [ ] A workspace that edits an issue trunk filed after the fork sees it
  as the same issue, not a collision, and `doctor` stays clean.
- [ ] A regression test covers the trunk-filed-after-fork edit.
- [ ] issues#22 is checked against the fix and closed or kept with a reason.
