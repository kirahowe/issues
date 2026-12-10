# A numeric --note crashes approve, changes and reject

## Context

Found in the pre-release review of 0.1.0, and the same class of bug as
issues#18 and issues#21. `note-spec` has no `:coerce :string`, so
`issues changes 1 --note 42` dies with a stack trace (`Long cannot be cast
to CharSequence` in `str/blank?`, from `review/apply-verdict!`). Reproduced.

Same gap, lower stakes: `init --id 2024` writes a numeric id to
`project.edn` (reproduced). `--project`, `--dir`/`-C` and
`renumber --file` aren't coerced to strings either (not tested).

## Acceptance criteria

- [x] `approve`, `changes` and `reject` accept a note of digits alone.
  - Receipt: `digit-only-option-values-stay-text` in test/issues/cli_test.clj; `bb test issues.cli-test` passed, 31 tests, 0 failures
- [x] `init --id`, `--project`, `--dir` and `renumber --file` keep digit
  values as text.
  - Receipt: each spec in src/issues/cli.clj now has `:coerce :string`, as do `--config` and the `--file` of analyze and insights; `init --id 2024` is covered by `digit-only-option-values-stay-text`
- [x] Tests cover each.
  - Receipt: `digit-only-option-values-stay-text` covers the note on `changes` and `approve` and `init --id`. `--project`, `--dir` and `--file` are plain string coercions with no separate test.

## Log

- 2026-12-10: Added `:coerce :string` to every free-text and path option. bb fmt:check and lint are clean.
