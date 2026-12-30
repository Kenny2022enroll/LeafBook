import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.dsl.LibraryExtension
import org.gradle.api.plugins.JavaPluginExtension
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinAndroidProjectExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension
import java.time.Duration

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
}

val commonOptInArgs = listOf(
    "-opt-in=kotlinx.coroutines.ExperimentalCoroutinesApi",
)

// Compose opt-ins are only valid where the Compose plugin is applied, otherwise kotlinc warns.
val composeOptInArgs = listOf(
    "-opt-in=androidx.compose.foundation.ExperimentalFoundationApi",
    "-opt-in=androidx.compose.foundation.layout.ExperimentalLayoutApi",
    "-opt-in=androidx.compose.animation.ExperimentalAnimationApi",
    "-opt-in=androidx.compose.ui.ExperimentalComposeUiApi",
)

subprojects {
    plugins.withId("com.android.library") {
        extensions.configure<LibraryExtension> {
            compileSdk = 35
            defaultConfig {
                minSdk = 26
                testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
            }
            compileOptions {
                sourceCompatibility = JavaVersion.VERSION_17
                targetCompatibility = JavaVersion.VERSION_17
            }
            testOptions {
                unitTests {
                    // Lets Robolectric-backed tests resolve resources and themes.
                    isIncludeAndroidResources = true
                }
            }
            lint {
                abortOnError = false
                checkReleaseBuilds = false
            }
        }
    }

    plugins.withId("com.android.application") {
        extensions.configure<ApplicationExtension> {
            compileSdk = 35
            defaultConfig {
                minSdk = 26
                targetSdk = 35
                testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
            }
            compileOptions {
                sourceCompatibility = JavaVersion.VERSION_17
                targetCompatibility = JavaVersion.VERSION_17
            }
            testOptions {
                unitTests {
                    isIncludeAndroidResources = true
                }
            }
            lint {
                abortOnError = false
                checkReleaseBuilds = false
            }
        }
    }

    plugins.withId("org.jetbrains.kotlin.android") {
        extensions.configure<KotlinAndroidProjectExtension> {
            compilerOptions {
                jvmTarget.set(JvmTarget.JVM_17)
                freeCompilerArgs.addAll(commonOptInArgs)
            }
        }
    }

    plugins.withId("org.jetbrains.kotlin.plugin.compose") {
        // The Compose plugin is applied by the Android modules; looking the extension up by
        // type keeps this working for a module that is not an Android one.
        extensions.findByType(KotlinAndroidProjectExtension::class.java)?.compilerOptions?.let { options ->
            options.freeCompilerArgs.addAll(composeOptInArgs)
        }
        extensions.findByType(KotlinJvmProjectExtension::class.java)?.compilerOptions?.let { options ->
            options.freeCompilerArgs.addAll(composeOptInArgs)
        }
    }

    plugins.withId("org.jetbrains.kotlin.jvm") {
        extensions.configure<JavaPluginExtension> {
            sourceCompatibility = JavaVersion.VERSION_17
            targetCompatibility = JavaVersion.VERSION_17
        }
        extensions.configure<KotlinJvmProjectExtension> {
            compilerOptions {
                jvmTarget.set(JvmTarget.JVM_17)
                freeCompilerArgs.addAll(commonOptInArgs)
            }
        }
    }

    // Pure JVM modules get their test stack from here; Android modules declare their own
    // because they need the androidx test runner instead of the plain JUnit one.
    plugins.withId("java") {
        dependencies {
            "testImplementation"(libs.junit)
            "testImplementation"(libs.kotlin.test)
        }
        // A parser that runs off the rails must fail, not hang a build or a CI runner.
        tasks.withType<Test>().configureEach {
            timeout = Duration.ofMinutes(10)
        }
    }
}
