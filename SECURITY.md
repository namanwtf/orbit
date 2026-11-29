# Security policy

Orbit handles one of the most sensitive things a phone knows: where you are.
We treat security and privacy bugs as the most urgent kind of bug.

## Reporting a vulnerability

Please **do not open a public issue** for a vulnerability.

Report it privately through GitHub: open the repository's **Security** tab →
**Report a vulnerability** (GitHub private vulnerability reporting). Include:

- what is affected (Android app version, pack builder script, workflow, server
  configuration);
- steps to reproduce, or a proof of concept;
- the impact you expect (for example: location leaves the device, a tampered
  pack is accepted, code runs from a pack file);
- whether and how you would like to be credited.

If private reporting is unavailable for some reason, open an issue titled
"Security: private contact requested" **without any details**, and a
maintainer will reach out.

## What to expect

- Acknowledgement within **5 working days**.
- An assessment and a plan (fix, mitigation or explanation) within
  **30 days**; we keep you informed along the way.
- A fix released as soon as it is ready, a GitHub security advisory, and
  credit for you unless you prefer otherwise.
- Please give us a reasonable time to ship a fix before you disclose publicly;
  90 days is the default, sooner once a fix is out.

Orbit is a volunteer project with no bug bounty.

## Scope

In scope:

- **The Android app** (`apps/android`): anything that sends location, searches
  or routes off the device beyond what the
  [privacy charter](docs/privacy-charter.md#network-calls) lists; network
  calls without user action; data readable by other apps; unsafe handling of
  downloaded files.
- **Region packs**: integrity checks (size and SHA-256 against `packs.json`)
  that can be bypassed; parsers (PMTiles, search, features, transit, routing
  tiles) that crash or misbehave on a malicious pack.
- **The pack builder and CI** (`infra/`, `.github/workflows/`): script
  injection, unsafe handling of downloaded inputs, secrets exposure, release
  asset tampering.
- **The web prototype** (`apps/web`) when it runs as documented.
- **Privacy charter violations**: a tracker, an undeclared permission or an
  undeclared network call is handled as a security bug.

Out of scope:

- Problems in upstream projects (MapLibre, Ferrostar, Valhalla, Planetiler,
  MOTIS, …) — please report them upstream; tell us too if Orbit is affected.
- Wrong map data (a missing road, a wrong speed limit): report it with the
  data issue form or fix it in OpenStreetMap.
- Third-party servers that a user configures, including public Valhalla or
  MOTIS instances.
- Attacks that need a rooted or already compromised device.

## Supported versions

Orbit has no stable release yet. Fixes go into the `main` branch and the next
build; there are no backports to older test builds.
