plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

dependencies {
    // The documents and the merge rules are the sync format: every client reads and writes
    // them, so they live in a module none of them owns.
    api(projects.core.model)
    api(libs.kotlinx.serialization.json)

    testImplementation(libs.kotlin.test)
}
