# R8 keep rules — audited against the shipped libraries in Phase 8
# (docs/R8_AUDIT.md records the audit and its evidence). Every rule below
# carries a one-line WHY; if a rule's reason no longer holds, delete it in the
# same PR that re-verifies a release build.
#
# Libraries that need NOTHING here on purpose: MapLibre and SQLCipher. Both are
# native libraries whose C++ looks Java classes up by name, and both ship
# consumer rules inside their AAR that R8 reads automatically: MapLibre keeps
# the gson types, NativeMapOptions, RenderingStats and TileOperation, and every
# one of the other 70 classes its .so names carries @Keep; SQLCipher keeps
# net.zetetic.** native methods, constructors and the fields its JNI writes.
# Adding a blanket -keep for either would only stop R8 shrinking code the
# libraries themselves declared removable. See docs/R8_AUDIT.md for the full
# per-library verdict (Room, Compose, ACRA, Coil, WorkManager, DataStore are
# covered there too).

# WHY: kotlinx.serialization resolves serializers through companion
# `serializer()` lookups and @Serializable annotations at runtime, and its
# official R8 recipe needs these attributes (Signature for the generic
# serializer() signatures, EnclosingMethod/InnerClasses for the synthetic
# classes it hops through). Room's generated code and ACRA's report objects
# also read annotations.
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod

# ---------------- kotlinx.serialization ----------------
# WHY (block): the rules are the official kotlinx.serialization R8 recipe, kept
# verbatim because the JSON backup/import path is the app's one irreplaceable
# data channel — a pruned serializer here corrupts backups, not just UI.
-dontnote kotlinx.serialization.**
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.landpoint.app.**$$serializer { *; }
-keepclassmembers @kotlinx.serialization.Serializable class com.landpoint.app.** {
    *** Companion;
    *** INSTANCE;
    kotlinx.serialization.KSerializer serializer(...);
}

# ---------------- Room ----------------
# WHY: Room's generated *_Impl classes reference entities directly, so these
# keeps are *probably* redundant with reachability — but the failure mode of
# being wrong is a release-only crash on the first database query, so they stay
# until someone proves the removal (recipe in docs/R8_AUDIT.md).
-keep class com.landpoint.app.data.model.** { *; }
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-dontwarn androidx.room.paging.**

# ---------------- OkHttp's optional TLS providers (via ACRA-http) ----------------
# WHY: ACRA's HTTP sender pulls in OkHttp, which probes Conscrypt, BouncyCastle
# and OpenJSSE by name at runtime. OkHttp's consumer rules already carry these
# -dontwarns, so they are belt-and-braces duplicates — kept because a dontwarn
# costs nothing at runtime and a missing one fails the build only when an
# upstream okhttp bump drops its own copy.

# ---------------- Misc ----------------
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
