# Record a format version in project.edn

## Context

`.issues/project.edn` holds only `{:id ...}`, so nothing on disk says
which file format a project uses. A CLI that is older than a project's
files can't notice the mismatch, and a later migration can't tell old
files from new ones. Kira chose this on 2026-12-20, during the 0.2.0
release review.

## Acceptance criteria

- [ ] `init` writes `:format 1` to a new project's `project.edn`.
- [ ] A `project.edn` with no `:format` reads as format 1, so existing projects need no edit.
- [ ] A command that writes to a project whose format is newer than the CLI knows refuses before touching anything, and says to upgrade.
- [ ] Reads of a newer-format project warn instead of failing.
- [ ] README states what format 1 covers: the EDN fields, a details file as one bare filename, the four standard sections, and criteria as `- [ ]`/`- [x]` items with nested `- Receipt:` lines.

## Plan

## Log
