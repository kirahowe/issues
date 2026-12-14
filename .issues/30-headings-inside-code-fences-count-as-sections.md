# Headings inside code fences count as sections

## Context

`h2-sections` and `section-range` in `criteria.clj` treat every line that
starts with `## ` as a heading, including lines inside ``` or ~~~ fences.
A details file that quotes an example details file in a code block (for
instance an issue about the details template itself) gets a false
`duplicate-section` error from `doctor` and `review`, and `ac` refuses to
edit it.

`has-h1?`, used by `add --body-file`, already skips fenced lines; the other
parsers should do the same, ideally through one shared helper.

## Acceptance criteria

- [x] A ## line inside a fenced code block in a details file is not treated as a section by structure, review or ac
  - Receipt: commit 7f8207c7 skips fenced lines in h2-sections, section-range, items and receipted-items
  - Receipt: criteria-test/structure 'headings and receipted items in a code fence are examples' and parse-skips-fenced-examples pass
  - Receipt: bb ci: 217 tests, 927 assertions, 0 failures
- [x] A test in criteria_test covers a fenced ## Acceptance criteria line
  - Receipt: criteria-test/fenced-criteria-heading-is-not-a-section, commit 9ca307c2

## Plan

## Log

- 2026-12-14: Fixed during the 0.2.0 release review.
