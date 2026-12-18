plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "io.leafbook.core.datastore"
}

dependencies {
    api(projects.core.model)
    implementation(projects.core.common)

    api(libs.androidx.datastore.preferences)
    api(libs.kotlinx.serialization.json)

    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
}
