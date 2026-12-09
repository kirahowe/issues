# A squash-merged worktree keeps holding its issues

## Context

Found in the pre-release review of 0.1.0. `workspace/layout` and
`changed-ids` use the merge-base fork as the baseline. When a worktree's
commits reach trunk without its HEAD becoming an ancestor of trunk
(squash or rebase merges, GitHub's common modes), the worktree keeps
counting as the copy that changed those issues.

Reproduced with git: `gr-feat` runs `start 2` and commits, the branch is
squash-merged into main, then `issues done 2` in the main checkout warns
and writes into gr-feat's files. Main's file stays `in-progress`, and
there's nothing to commit on main. The list shows `done@gr-feat`
indefinitely, and deleting the worktree loses the change. The
quiet-workspace warning only fires after 7 days.

## Acceptance criteria

- [ ] Once a worktree's issue changes are on trunk by content, trunk's
  copy owns the issue again and edits from the main checkout land there.
- [ ] A regression test covers a squash-merged branch.
