package com.landpoint.app.benchmark

/**
 * The application id every measurement in this module targets.
 *
 * `:app`'s `benchmark` build type carries no `applicationIdSuffix` — only the
 * debug build type adds one — so the id is the base id from the app's
 * `defaultConfig`. Pointing the benchmarks at the debug app id instead would
 * try to measure a debuggable process, which Macrobenchmark refuses to do.
 */
internal const val TARGET_PACKAGE = "com.landpoint.app"
