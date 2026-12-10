# Show an issue's status the same in every workspace

## Context

An issue's status lives in its `.edn` file, which is versioned with the
code, so each jj workspace or git worktree has its own copy. A status
change made in one workspace is invisible everywhere else until that
commit lands and the other copies update.

Seen on 2026-10-24 in relay: an agent verified eight issues and ran
`issues --dir ~/code/projects/.next/verify/relay done <n>` for each, in
the `verify-review` workspace. The commit "Close the eight issues
verified on main" (`ypqzonvs`) never reached main. The project root's
`.issues` still says `review` for all eight, so `issues list` in the root,
`issues attention`, and overview (which reads the root) all show work
waiting on Kira that is already finished.

The same split happens in the other direction. An agent that runs `issues
start` in its workspace looks idle to everything that reads the root.

Status is coordination state. The code it describes is versioned per
workspace, but everyone needs to agree on the status now. Today every
reader picks a copy, and the root is usually not the one an agent
changed.

## Acceptance criteria

- [x] Kira has decided how this works. Two options:
      (a) lifecycle state (status, and maybe priority and blockers) moves
      out of the versioned files into one store per project that every
      workspace shares, while titles and details stay versioned; or
      (b) status stays versioned, and readers resolve it as trunk's value
      overlaid by every live workspace's uncommitted or unlanded change,
      with the workspace named.
  - Receipt: Kira chose (b) on 2026-11-19 to keep the files readable,
    and chose that writes go to the copy holding an issue's live state.
- [x] A status change made in any workspace or worktree of a project
      shows in `issues list`, `attention` and `next` from the root and
      from every other workspace, without landing first.
  - Receipt: `worktrees-share-live-state` and
    `edits-go-to-the-copy-holding-the-issue` in
    test/issues/workspace_test.clj and workspace_cli_test.clj; `bb test`
    ran 170 tests, 0 failures
  - Receipt: read-only in relay.p2c, `issues list --json` shows #168,
    #232 and #255 as blocked (trunk's state) where p2c's own files say
    ready; `issues prime` there reports the same counts as the root
- [x] Two workspaces changing one issue's status do not lose either
      change silently. The later one wins with a record, or the conflict
      is reported.
  - Receipt: the conflict is reported and edits refused until `--force`:
    `two-copies-changing-an-issue-differently-conflict`,
    `copies-that-disagree-refuse-edits-until-forced`
- [x] `doctor` reports a status that disagrees between workspaces, if
      option (b) leaves that possible.
  - Receipt: `workspace-conflict`, `id-collision` and `quiet-workspace`
    problems from `issues.workspace/overlay`, commit kksvtrxm
- [x] The issues skill says where status is read and written, so agents
      in workspaces need no special handling.
  - Receipt: "Working copies" in skills/issues/SKILL.md, commit zvnxwrko

## Plan

Related: issues#2 (renumber after a workspace lands) runs into the same
per-workspace split for ids. overview reads `issues list` from a
project's root and gets this for free once the CLI resolves it.

## Log

- 2026-11-19 Built option (b). Trunk is the local main/master/trunk
  bookmark (relay's `trunk()` pointed at a stale main@origin). A copy
  changed an issue when its file differs from the blob at its fork from
  trunk, which ignores stale checkouts; choosing the newest file by
  mtime would have let relay's old workspaces win. Commits kksvtrxm,
  ktrkqpok, zvnxwrko. The copy of the skill installed under
  ~/.claude-kira/skills is separate (see #5) and was not updated.
- 2026-12-10 approved: Approved; the false id collision after a late fork is tracked in #23
