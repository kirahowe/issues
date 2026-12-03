# set with a bare number value crashes: Long cannot be cast to CharSequence

## Context

From an external bug report: `issues set <n> related 6` crashes because the
value is read as a number instead of a string.

Reproduced on 2026-12-03 in a scratch project. `issues set 1 related 2` exits 1
with `ClassCastException: java.lang.Long cannot be cast to
java.lang.CharSequence`, thrown from `clojure.string/split` on the way into
`coerce-ref-set`. `18,` fails the same way. A `project#id` value such as
`issues#18` works, and so does a comma list with more than one id.

The cause looks like babashka.cli's auto-coercion. The `set` command maps its
positionals with `:args->opts [:id :field :value]` and gives `:value` no
`:coerce`, so babashka.cli turns a numeric-looking string into a Long before
`cmd-set` sees it. Any field fed a bare number hits this. `related` and
`blocked-by` are the obvious ones, but a numeric tag would too.

issues#18 (`add -p 2` placed after the title crashes with `Long cannot be cast
to Named`) seems to have the same cause: `cmd-add` re-parses its args with no
`:coerce` for `:priority`, and `coerce-opt` calls `name` on the Long. It
probably makes sense to fix both together. The issues skill also documents this
as a known gotcha ("A single numeric `set` value can also be auto-coerced and
fail"), and that note can go once this is fixed.

## Acceptance criteria

- [ ] `issues set <n> related 6` records `6` as a related issue
- [ ] `issues set <n> blocked-by 6` records the single blocker
- [ ] `issues set <n> tags 2026` stores the tag as the string `"2026"`
- [ ] A regression test covers a bare numeric `set` value

## Plan

Declare `:coerce {:value :string}` on the `set` command, or otherwise keep
`:value` a string, rather than patching each field's coercer to accept Longs.

## Log

- 2026-12-03: filed from an external report and reproduced. Linked to #18 as
  the same root cause.
