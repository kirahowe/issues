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

- [ ] A ## line inside a fenced code block in a details file is not treated as a section by structure, review or ac
- [ ] A test in criteria_test covers a fenced ## Acceptance criteria line

## Plan

## Log
