// Kotlin DSL evaluates `pluginManagement {}` in a first compilation pass that sees no import and
// no other declaration of this file. The mirror selection is therefore written out inline there
// and shared with `dependencyResolutionManagement {}` only through the named URLs below.
//
// Mirror values (property `leafbook.mavenMirror` or env LEAFBOOK_MAVEN_MIRROR):
//   huawei   – single repository proxying Google Maven, Maven Central and the plugin portal
//              (default; the only mirror in mainland China that was measured at multi-MB/s)
//   tencent  – same coverage but very slow for large artifacts
//   aliyun   – fast for what it has, but does not proxy KSP artifacts reliably
//   none     – google() + mavenCentral() + gradlePluginPortal() only
//
// When a mirror is active the official repositories are intentionally *omitted*: Gradle would
// otherwise probe dl.google.com for every artifact the mirror does not carry, and each probe
// blocks for the full connect timeout on networks where Google Maven is unreachable.

val HUAWEI_MAVEN = "https://mirrors.huaweicloud.com/repository/maven/"
val TENCENT_MAVEN = "https://mirrors.cloud.tencent.com/nexus/repository/maven-public/"
val ALIYUN_GOOGLE = "https://maven.aliyun.com/repository/google/"
val ALIYUN_PUBLIC = "https://maven.aliyun.com/repository/public/"

// Scripts initialise properties top-down: this must stay above every block that reads it.
val mavenMirror: String = providers.gradleProperty("leafbook.mavenMirror")
    .orElse(providers.environmentVariable("LEAFBOOK_MAVEN_MIRROR"))
    .map { it.trim().lowercase() }
    .getOrElse("huawei")

pluginManagement {
    val mirror = providers.gradleProperty("leafbook.mavenMirror")
        .orElse(providers.environmentVariable("LEAFBOOK_MAVEN_MIRROR"))
        .map { it.trim().lowercase() }
        .getOrElse("huawei")
    repositories {
        when (mirror) {
            "huawei" -> maven("https://mirrors.huaweicloud.com/repository/maven/")
            "tencent" -> maven("https://mirrors.cloud.tencent.com/nexus/repository/maven-public/")
            "aliyun" -> {
                maven("https://maven.aliyun.com/repository/google/")
                maven("https://maven.aliyun.com/repository/public/")
                maven("https://maven.aliyun.com/repository/gradle-plugin/")
            }
            else -> {
                google()
                mavenCentral()
                gradlePluginPortal()
            }
        }
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        when (mavenMirror) {
            "huawei" -> maven(HUAWEI_MAVEN)
            "tencent" -> maven(TENCENT_MAVEN)
            "aliyun" -> {
                maven(ALIYUN_GOOGLE)
                maven(ALIYUN_PUBLIC)
            }
            else -> {
                google()
                mavenCentral()
            }
        }
    }
}

rootProject.name = "leafbook"

// Lets module scripts depend on each other as `projects.core.model` instead of string paths.
enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

// Ordered app -> features -> core. Features never depend on each other; only `:app` wires them.
include(":app")
include(":feature:bookshelf")
include(":feature:onboarding")
include(":feature:reader")
include(":feature:settings")
include(":feature:stats")
include(":core:common")
include(":core:model")
include(":core:parser")
include(":core:layout")
include(":core:network")
include(":core:sync")
include(":core:web")
include(":core:database")
include(":core:datastore")
include(":core:data")
include(":core:files")
include(":core:ui")
include(":core:tts")

