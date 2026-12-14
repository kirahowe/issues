# UI and TUI compute problems they never show

## Context

The UI and TUI loaders in `cli.clj` (`ui-loader`) call `project/read-project`
or `snapshot/build` on every refresh. Both compute `:problems`, which since
the details structure check means reading the details file of every open
issue. Neither `ui.clj` nor `tui.clj` seems to use `:problems`, so that
work is wasted on each refresh.

Commands that only need issues already moved to `project/read-issues`. The
loaders weren't moved because they need the project shape (id, path,
workspaces), not just the issues.

Check first whether anything in the UI shows problems. If nothing does,
give the loaders a way to read projects without problems.

## Acceptance criteria

- [ ] ui and tui refresh without reading any details file
- [ ] Anything the ui or tui does display about problems still appears

## Plan

## Log
