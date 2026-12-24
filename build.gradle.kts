plugins {
    id("com.android.application") version "9.4.1" apply false
    kotlin("jvm") version "2.4.20" apply false
    kotlin("plugin.serialization") version "2.4.20" apply false
    kotlin("plugin.compose") version "2.4.20" apply false
    id("com.google.devtools.ksp") version "2.3.12" apply false
    id("androidx.room") version "2.8.5" apply false
    // fails the build when a dependency carries a licence that is not on the allow list (keeps the app closed-source safe)
    id("app.cash.licensee") version "1.14.1" apply false
}

/** Licences that allow a closed-source app. GPL, LGPL, AGPL, MPL, EPL and unknown licences are NOT listed, so they fail. */
val permissiveLicences = listOf("Apache-2.0", "MIT", "BSD-2-Clause", "BSD-3-Clause", "ISC", "0BSD", "Unlicense", "CC0-1.0")
extra["permissiveLicences"] = permissiveLicences
