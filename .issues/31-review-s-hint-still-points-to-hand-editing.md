# review's hint still points to hand-editing

## Context

When `issues review` refuses an issue, `check-reviewable!` in `cli.clj`
tells the agent to check off each criterion in the details file and add a
nested `- Receipt:` line by hand. `issues ac check` now does that and
always writes something review accepts, so the hint should point there.

The exception is a details file with structure errors (a duplicate
section, a stray criterion): `ac` refuses those, so the hint has to keep
pointing at the file in that case.

## Acceptance criteria

- [x] When review refuses for unchecked or unreceipted criteria, the hint names issues ac and ac check
  - Receipt: check-reviewable! in src/issues/cli.clj, commit 379fde80
  - Receipt: cli-test/review-needs-receipts asserts 'issues ac check 1 <n> --receipt' and 'issues ac add 3'
- [x] When the refusal is a structure error, the hint still says to fix the file by hand, since ac refuses such files
  - Receipt: cli-test/review-needs-receipts 'a malformed file is fixed by hand' asserts the path and no ac check hint

## Plan

## Log

- 2026-12-14: Fixed during the 0.2.0 release review.
