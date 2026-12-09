# start --force take-over leaves the issue held by the original workspace

## Context

Found in the pre-release review of 0.1.0. `cli/take-over!` copies the
issue's files into this copy, but the original workspace's change stays
in place. With identical content, other copies still resolve the holder
as the first copy by name, so their writes go there.

Reproduced with jj: in ws2, `start 2 --force` takes #2 over from ws1.
`done 2` from default then writes into ws1, and #2 becomes a
workspace-conflict between ws1 and ws2. When the take-over is on a
different day from the original edit, the bumped `:updated` makes the
copies differ immediately, so it's a conflict straight away.

## Acceptance criteria

- [ ] After a take-over, every copy resolves the taking copy as the holder.
- [ ] A regression test covers a take-over followed by a write from a
  third copy.
