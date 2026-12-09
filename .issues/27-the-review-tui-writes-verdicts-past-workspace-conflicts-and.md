# The review TUI writes verdicts past workspace conflicts and with stale trunk text

## Context

Found in the pre-release review of 0.1.0, by reading the code; not
reproduced. The CLI refuses to write an issue in `:conflict` without
`--here` (`write-target!`), but `tui/apply-effect!` calls
`review/apply-verdict!` directly, with no such check.

`apply-verdict!` also materializes the `:trunk-text` captured when the TUI
loaded. If trunk or this copy changed the issue while the TUI was open,
the verdict overwrites the local edn and md with load-time text.

## Acceptance criteria

- [ ] Reproduce both cases, or record why they can't happen.
- [ ] A TUI verdict on a conflicted issue is refused the way the CLI
  refuses it.
- [ ] A verdict re-reads the issue's current state before writing.
