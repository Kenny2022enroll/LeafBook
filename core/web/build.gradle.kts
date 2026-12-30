plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "io.leafbook.core.web"
}

dependencies {
    // The parser and the domain model the phone uses as well: the browser reads the same books
    // the app reads. The sync format is here for the rules that put the marks together.
    implementation(projects.core.model)
    implementation(projects.core.parser)
    implementation(projects.core.sync)
    implementation(projects.core.common)

    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
}