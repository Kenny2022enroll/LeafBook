plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "io.leafbook.core.data"
}

dependencies {
    api(projects.core.database)
    api(projects.core.datastore)
    api(projects.core.parser)
    api(projects.core.model)
    api(projects.core.common)
    implementation(projects.core.files)
    // The sync format and the merge rules: shared with every client that writes them.
    api(projects.core.sync)
    // The web reader the phone serves to the other devices in the network.
    api(projects.core.web)

    api(projects.core.network)
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    // The WebDAV listing reader falls back to kxml2 in a test without Android classes; the app
    // only compiles against it, so the engine has to be put on this module's test classpath.
    testImplementation(libs.kxml2)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
}
