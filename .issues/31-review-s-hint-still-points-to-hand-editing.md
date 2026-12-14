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

- [ ] When review refuses for unchecked or unreceipted criteria, the hint names issues ac and ac check
- [ ] When the refusal is a structure error, the hint still says to fix the file by hand, since ac refuses such files

## Plan

## Log
