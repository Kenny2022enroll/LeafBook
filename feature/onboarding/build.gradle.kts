plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "io.leafbook.feature.onboarding"
}

dependencies {
    implementation(projects.core.data)
    implementation(projects.core.layout)
    implementation(projects.core.model)
    implementation(projects.core.common)
    implementation(projects.core.ui)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.kotlin.test)
}
