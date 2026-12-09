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

- [ ] `approve`, `changes` and `reject` accept a note of digits alone.
- [ ] `init --id`, `--project`, `--dir` and `renumber --file` keep digit
  values as text.
- [ ] Tests cover each.
