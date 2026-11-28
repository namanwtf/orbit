## What and why

<!-- What does this change, and why? Link the issue it closes, e.g. "Closes #12". -->

## How it was tested

<!-- Commands you ran (see CONTRIBUTING.md, "Tests per area"), regions you tried
     (ideally one right-hand and one left-hand traffic region), device or
     emulator, simulation or real drive. -->

## Screenshots

<!-- For UI changes: before / after, night and day theme. Delete if not relevant. -->

## Checklist

- [ ] Tests added or updated, and the checks for the changed areas pass.
- [ ] **Privacy:** no trackers, analytics or Play Services; no new network
      call — or it is opt-in and listed in `docs/privacy-charter.md`.
- [ ] **Battery and size:** no new polling, timers or per-frame work while
      nothing changes; any new dependency is justified below (purpose, size,
      licence, no network calls of its own).
- [ ] **Data:** no downloaded or built data in the diff (packs, tiles, PBFs,
      GTFS, APKs, build output); new data sources are open and listed in
      `docs/data-sources.md` with their attribution.
- [ ] **Global:** no single-country assumptions in shared defaults (driving
      side, units, formats).
- [ ] Docs updated where behaviour changed (area README, roadmap).

## Notes for reviewers

<!-- Trade-offs, follow-ups, new dependencies and why. -->
