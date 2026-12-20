# Add a migrate command that turns criteria bullets into checkboxes

## Context

relay's details files list most acceptance criteria as plain bullets
(`- The renderer measures...`) instead of `- [ ]` items. On 2026-12-20,
`doctor` in relay counted 162 ready or in-progress issues with no
criteria, and 161 of them had details files. Under 0.2.0, `issues start`
refuses every one of those, and `review` already refused them in 0.1.0.

Kira decided on 2026-12-20 that checkboxes stay the only criteria
syntax, and that a one-time command converts existing files.

## Acceptance criteria

- [ ] `issues migrate` rewrites each top-level `- ` bullet under `## Acceptance criteria` to `- [ ] `, in every open issue's details file, and leaves bullets in other sections and inside code fences alone.
- [ ] Wrapped bullet lines and nested lines stay attached to their item.
- [ ] `issues migrate --dry-run` lists the issues and lines it would change and writes nothing.
- [ ] It skips a details file with structure errors and names it, rather than guessing.
- [ ] Running it twice changes nothing the second time.
- [ ] A dry run in relay shows the no-criteria warnings it would clear.
- [ ] The 0.2.0 upgrade notes tell users to run it before `start` and `set status ready` begin refusing.

## Plan

## Log
