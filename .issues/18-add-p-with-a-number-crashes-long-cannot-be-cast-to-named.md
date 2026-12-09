# add -p with a number crashes: Long cannot be cast to Named

## Context

`issues add three -p 2` (the flag after the title) crashed with
`ClassCastException: java.lang.Long cannot be cast to clojure.lang.Named`.
`cmd-add` re-parses everything after `add` with babashka.cli, which turned `2`
into a Long, and `coerce-opt` then called `name` on it. `list -p 2` failed the
same way. Same cause as issues#21.

## Acceptance criteria

- [x] `add <title> -p 2` reports an invalid priority instead of crashing
  - Receipt: `add-files-an-inbox-request` in test/issues/cli_test.clj, change zmmmukrl
  - Receipt: by hand in a scratch project, `add three -p 2` and `list -p 2` both exit 1 with `--priority: must be one of p0, p1, p2, p3`
- [x] A numeric `--tags` value on `add` is stored as a string tag
  - Receipt: `add-files-an-inbox-request` asserts `--tags 2026` gives `#{"2026"}`, change zmmmukrl

## Log

- 2026-12-09: fixed together with #21 in change zmmmukrl. The text options on `add`
  and `list` now declare `:coerce :string`. `bb test` passed, 194 tests, 0
  failures.
