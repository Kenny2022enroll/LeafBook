plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(projects.core.model)
    implementation(projects.core.parser)
    implementation(projects.core.common)
}
