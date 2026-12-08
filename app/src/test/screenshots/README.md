# Screenshot baselines

These PNGs are the committed baselines for the visual regression gate
(`.github/workflows/screenshot.yml`, Phase 7 of `docs/IMPLEMENTATION_PLAN.md`).
Every test class in `../java/com/landpoint/app/ui/screenshot/` renders one or
more surfaces on the JVM through Roborazzi + Robolectric Native Graphics and
compares what it draws against the image of the same name here. A PR that
changes what a screen looks like fails the job until the baseline is refreshed
— which is the point.

## File naming

`<surface>_<light|dark>_<en|in>.png` — theme and locale are baked into the
name because they are baked into the qualifiers each test runs under
(`@Config(qualifiers = ...)`). Composites with caller-provided strings are
locale-independent by construction and carry only `_en`.

## Recording a refreshed baseline

```bash
./gradlew recordRoborazziDebug
```

That runs the same tests in write mode and overwrites these files with the
current look. Review the diff, and commit the PNGs together with the code
change. CI can also do it: run the **Screenshots** workflow with
`mode = record` and copy the uploaded artifact over this directory.

## The Room-backed screens

The Parcels list and Settings are backed by ViewModels wired from the app's
dependency graph — repository, DataStore, offline-map stores — which the first
cut of the gate left uncaptured: constructing them needs the whole graph. On the
JVM everything they need actually works (SQLCipher's native library is the one
thing that cannot load, and the app already carries on unencrypted when it is
missing — which is exactly what the captures report), so both screens are now
gated through the real ViewModels, constructed the way the graph constructs
them, with one deliberate swap: the
repository points at a per-test in-memory Room database the test seeds
directly — six parcels around Bogor and Jakarta for the list, a small account
with one binned parcel for Settings. The in-memory database is fresh for every
capture (the app's own database is a process-wide singleton whose rows
would otherwise leak between test classes through Robolectric's reused
classloader), and the capture waits for the ViewModel's settled state before
composing, so the seeded records and not a loading frame are what gets gated.

## What the map area shows

Robolectric cannot load MapLibre's native renderer, so on the JVM every map
bearing screen draws the app's own fallback message (see `MapLibreInit` and
`LandMap`) instead of tiles. That fallback is exactly what gets captured: the
gate covers the chrome around the map — sheets, bars, cards, buttons — while
tile rendering itself stays with the Maestro e2e job on a real emulator.

## Determinism

- Animations are frozen (`settleAnimations()` puts the animator scale at 0,
  the same "reduced motion" path the app honours), so a capture is always the
  settled frame.
- The preview's coach mark is marked seen before the first frame; otherwise
  its asynchronous DataStore read could land on either side of a capture.
- The Room-backed screens seed fixed records with fixed epoch-millis
  timestamps and wait for the ViewModel's settled state before composing, so
  no capture races a database or DataStore read and no month heading drifts.
- Same Robolectric version, same SDK level (34), same qualifiers — the bytes
  are reproducible. A robolectric upgrade is expected to change rendering
  enough to require a one-time baseline refresh.
