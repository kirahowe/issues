# JSON and EDN output carry internal trunk-text and effective-tags keys

## Context

Found in the pre-release review of 0.1.0. In a copy behind trunk,
`list --json` includes `trunk-text` for trunk-held issues, which is the
full edn and details text of each one. Every listed issue also gets
`effective-tags`, and `snapshot` probably carries both. Reproduced for
`list --json`. Scripts that read the JSON see a bigger payload and keys
that were never meant to be public.

## Acceptance criteria

- [x] Decide whether `effective-tags` is part of the output contract.
  - Receipt: Kira's decision on 2026-12-20, in this issue's Log: keep effective-tags, documented
- [ ] `trunk-text` does not appear in `--json`/`--edn` output of `list`,
  `show` or `snapshot`.
- [ ] README documents `effective-tags` as an output field: own tags plus tags inherited from an epic's :parts, one level

## Log
- 2026-12-20: Kira decided `effective-tags` stays in the output as a documented field. `trunk-text` comes out everywhere.
