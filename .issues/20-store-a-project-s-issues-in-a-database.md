# Store a project's issues in a database

## Context

Kira, 2026-11-25: a real database may make sense as a storage backend
someday. Not planned yet.

issues#19 adds GitHub as a second backend behind one storage interface,
next to the files in `.issues/`. A database would be a third
implementation of that interface, with the same rule as GitHub: a
project has exactly one source of truth, and nothing reconciles two.

Nobody has said yet what a database would be for, whether that's speed
on large project sets, queries the files can't answer, or sharing
between machines without GitHub. That question comes first.

## Acceptance criteria

- [ ] Kira has said what problem a database backend would solve, and
  whether to build it.

## Plan

## Log

- 2026-11-25: Filed as an idea while scoping issues#19. Waits on #19's
  backend interface.
