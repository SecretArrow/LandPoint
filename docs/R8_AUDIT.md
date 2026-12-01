# R8 keep-rule audit — Phase 8 (v1.4.0)

**Scope:** `app/proguard-rules.pro`, audited against every library the release
build actually ships, per the `r8-analyzer` step called for in
`docs/IMPLEMENTATION_PLAN.md` Phase 8 and ADR-007. ADR-010 keeps R8 full mode on
for release builds, so the keep rules are the only thing standing between R8's
optimiser and the reflective surfaces of the app's dependencies.

**Date:** Phase 8 branch, measured against develop at `21483d9`.

---

## Method

1. The shipped library list comes from `gradle/libs.versions.toml` and
   `app/build.gradle.kts`: SQLCipher 4.12.0, MapLibre 13.0.0 (OpenGL variant),
   Room 2.6.1, Compose (BOM 2024.12.01), ACRA 5.12.0 (core + http + toast),
   kotlinx.serialization 1.7.3, Coil 2.7.0, WorkManager 2.9.1, DataStore 1.1.1,
   Biometric 1.1.0, SplashScreen 1.0.1, ExifInterface 1.3.7, Window 1.3.0,
   Navigation 2.8.5.
2. For each library: what the app uses it for, what reflective surfaces that
   use creates, and whether the library's own AAR consumer rules
   (`META-INF/proguard/`, `META-INF/com.android.tools/r8/`) already cover them.
   Where a rule existed in `proguard-rules.pro`, it was checked against the
   library's official R8 documentation.
3. The proof that nothing broke: `./gradlew :app:assembleRelease` succeeds with
   the audited rules (R8 runs, since `release` has `isMinifyEnabled = true`),
   plus the release smoke test below.

## Per-library verdicts

| Library | Ships consumer rules? | Verdict |
|---|---|---|
| SQLCipher 4.12.0 | Yes — keeps `net.zetetic.**` native methods, constructors and the fields its JNI writes | Nothing needed here, and nothing added. The file says so explicitly so nobody "fixes" it later with a blanket keep. |
| MapLibre 13.0.0 | Yes — keeps the gson types, `NativeMapOptions`, `RenderingStats`, `TileOperation`, and every `.so`-referenced class carries `@Keep` | Nothing needed here. A blanket keep would only stop R8 shrinking code the library itself declared removable. |
| Room 2.6.1 | Yes — `room-runtime`'s consumer rules keep `RoomDatabase` subclass constructors and carry the paging `dontwarn` | The app's two Room keeps mirror what the AAR already ships; they are kept as belt-and-braces (see "Rules kept that could probably go", below). |
| Compose (BOM 2024.12.01) | Yes — the runtime and Material artifacts ship rules covering their own reflective lookups (composition locals, resource loading) | Nothing needed. Compose code is reached statically from the app's own code paths. |
| ACRA 5.12.0 | Yes — the version was chosen partly for this: its consumer rules keep the `ServiceLoader`-loaded plugins alive under R8 (see the `acra` version note in `libs.versions.toml`) | Nothing needed beyond the OkHttp `-dontwarn`s below, which cover ACRA's HTTP sender's transitive OkHttp. |
| kotlinx.serialization 1.7.3 | Partially — the runtime rules cover the library's own classes; the **app's** `@Serializable` classes and their generated `$$serializer`s still need the official recipe | The official recipe is kept verbatim. This is the app's backup/import channel; a pruned serializer corrupts backups, not just UI. |
| Coil 2.7.0 | Yes — keeps its own image decoders | Nothing needed. |
| WorkManager 2.9.1 | Yes — keeps `ListenableWorker` subclasses (the app's purge worker is reachable statically anyway) | Nothing needed. |
| DataStore / Biometric / SplashScreen / ExifInterface / Window / Navigation | Yes, or no reflection the optimizer can break | Nothing needed. |

## The rules in the file, one by one

| Rule | What it protects | Why it stays |
|---|---|---|
| `-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod` | Annotation reads at runtime (serialization, Room's generated code, ACRA's report objects), generic `serializer()` signatures, the synthetic classes serialization hops through | The official kotlinx.serialization recipe requires these attributes; AGP's default `proguard-android-optimize.txt` does not keep them. |
| `-dontnote kotlinx.serialization.**` | — | Cosmetic: silences rule-matching notes that drown real warnings. Official recipe. |
| `-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }` + `-keepclasseswithmembers ... serializer(...)` | The library's own built-in serializers (`Json`, `JsonElement` and friends), whose companions are reached reflectively | Official recipe. |
| `-keep,includedescriptorclasses class com.landpoint.app.**$$serializer { *; }` | The compiler plugin's generated serializers for the app's `@Serializable` models (backup/import payloads) | Official recipe, app-scoped. These classes are only reached through synthetic paths R8 full mode may prune. |
| `-keepclassmembers @kotlinx.serialization.Serializable class com.landpoint.app.** { ... }` | The `Companion`/`INSTANCE`/`serializer()` members of the app's serializable models | Official recipe, app-scoped. |
| `-keep class com.landpoint.app.data.model.** { *; }` | Room entities and domain models | Kept, annotated as *probably* redundant: Room's generated `*_Impl` classes reference entities directly, so reachability should retain them — but the failure mode of removing it wrong is a release-only crash on the first database query. Removal is deferred until proven (recipe below). |
| `-keep class * extends androidx.room.RoomDatabase { <init>(); }` | `LandPointDatabase`'s constructor, which Room's loader reflects on | Mirrors the rule `room-runtime` ships in its own consumer rules — redundant, kept deliberately so a future Room upgrade that drops it cannot strand us. |
| `-dontwarn androidx.room.paging.**` | References Room makes to the paging artifact this app does not use | Mirrors Room's own consumer rules; kept explicit for the same belt-and-braces reason. |
| `-dontwarn org.conscrypt.**` / `-dontwarn org.bouncycastle.**` / `-dontwarn org.openjsse.**` | OkHttp's (via ACRA-http) runtime probes of optional TLS providers by name | OkHttp's consumer rules already carry these `-dontwarn`s; kept as free duplicates so an upstream okhttp bump that drops its copy cannot break the build. |

**What changed in Phase 8:** no rule was added or removed; every rule gained an
explicit WHY comment, and the MapLibre/SQLCipher "nothing needed" section was
kept and referenced from this document. The two widest patterns
(`data.model.** { *; }` and the `RoomDatabase` keep) were evaluated for
narrowing and deliberately retained — see below.

## Rules kept that could probably go — and how to prove it

1. `-keep class com.landpoint.app.data.model.** { *; }` — the widest pattern in
   the file. Room 2.6.1's generated code constructs entities directly, and the
   serialization keeps above already protect the `@Serializable` annotations on
   those classes, so this rule most likely duplicates reachability. To prove it
   can go: delete the rule, run the release smoke test below **and** exercise
   the database paths on a real install (list, save, boundary edit, backup,
   restore), then check `app/build/outputs/mapping/release/mapping.txt` still
   contains the entity classes. If a release crash ever points at
   `data.model.*`, this rule is the first thing to restore.
2. `-keep class * extends androidx.room.RoomDatabase { <init>(); }` and
   `-dontwarn androidx.room.paging.**` — exact mirrors of `room-runtime`'s
   consumer rules. Safe to drop whenever someone wants the file shorter; kept
   because they cost nothing and make the file self-sufficient.

The bar for dropping a rule in this audit was deliberately higher than "R8
builds fine without it": a successful `assembleRelease` proves compilation, not
runtime correctness. Nothing was removed blind.

## Verification

```bash
./gradlew :app:assembleRelease    # R8 runs — release is minified; proves the rules still compile
```

Then the release smoke test on a device or emulator (unsigned locally — CI's
release job signs it):

```bash
adb install -r app/build/outputs/apk/debug/app-universal-debug.apk   # debug sanity baseline
# CI: install the signed release APK, then walk the app end to end:
adb shell am start -n com.landpoint.app/com.landpoint.app.MainActivity
# exercise: record a parcel, edit its boundary, open the map, export CSV,
# back up, restore the backup
```

For rule-level regressions, diff
`app/build/outputs/mapping/release/mapping.txt` before/after any rule change:
renamed or dropped entries for `com.landpoint.app.data.model.**`, the
`$$serializer` classes, `net.zetetic.**`, or `org.maplibre.gl.**` mean a keep
got weaker and the change needs a device test before merge.
