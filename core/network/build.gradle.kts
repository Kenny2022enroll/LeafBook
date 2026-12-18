plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

dependencies {
    api(libs.okhttp)
    api(libs.kotlinx.serialization.json)
    api(projects.core.model)
    implementation(projects.core.common)
    // The pull parser API and engine for reading WebDAV listings. Android ships both, and the copy in
    // the jar clashes with it in a minified build, so the jar is only compiled against and only
    // runs in the JVM tests here.
    compileOnly(libs.kxml2)

    testImplementation(libs.kxml2)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.okhttp.tls)
    testImplementation(libs.kotlinx.coroutines.test)
}
