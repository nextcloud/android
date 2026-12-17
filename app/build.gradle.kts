/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-FileCopyrightText: 2025 Jimly Asshiddiqy <jimly.asshiddiqy@accenture.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

import com.github.spotbugs.snom.Confidence
import com.github.spotbugs.snom.Effort
import com.github.spotbugs.snom.SpotBugsTask
import com.karumi.shot.ShotExtension
import org.gradle.api.tasks.testing.logging.TestLogEvent
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

val shotTest = providers.environmentVariable("SHOT_TEST").orNull == "true"
val ciBuild = providers.environmentVariable("CI").orNull == "true"
val perfAnalysis = providers.gradleProperty("perfAnalysis").isPresent
val coverage = providers.gradleProperty("coverage").isPresent
val instrumentedTestBuild = coverage || shotTest ||
    gradle.startParameter.taskNames.any { it.contains("AndroidTest", ignoreCase = true) }
val enableR8 = !instrumentedTestBuild
val conscryptFlavors = listOf("generic", "huawei", "versionDev", "qa")

val allAbis = listOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
val localDebugAbis = when (System.getProperty("os.arch")) {
    "aarch64", "arm64" -> listOf("arm64-v8a")
    else -> listOf("arm64-v8a", "x86_64")
}

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.spotless)
    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kotlin.parcelize)
    alias(libs.plugins.spotbugs)
    alias(libs.plugins.detekt)
    // needed to make renovate run without shot, as shot requires Android SDK
    // https://github.com/pedrovgs/Shot/issues/300
    if (System.getenv("SHOT_TEST") == "true") alias(libs.plugins.shot)
    checkstyle
    pmd
    id("nextcloud.jacoco-report")
}

println(
    "Gradle uses Java ${System.getProperty("java.version")} " +
        "(${System.getProperty("java.vm.vendor")} ${System.getProperty("java.vm.version")})"
)

configurations.configureEach {
    // via prism4j, already using annotations explicitly
    exclude(group = "org.jetbrains", module = "annotations-java5")

    resolutionStrategy.eachDependency {
        when (requested.group) {
            "com.fasterxml.jackson.core" if requested.name == "jackson-core" -> {
                useVersion(libs.versions.jacksonCoreVersion.get())
            }
            "commons-logging" if requested.name == "commons-logging" -> {
                useTarget(libs.slfj)
            }
            "org.hamcrest" -> {
                useVersion("2.2")
                because(
                    "Align hamcrest on compile and runtime. 1.3 (via junit) exposes fixed-arity " +
                        "anyOf/allOf overloads that 2.2 (via androidx.test) removed, causing NoSuchMethodError."
                )
            }
        }
    }
}

val ndkEnv = rootDir.resolve("ndk.env").readLines().associate { line ->
    val (key, value) = line.split("=")
    key to value
}

val ncTestServerUsername = providers.gradleProperty("NC_TEST_SERVER_USERNAME").get()
val ncTestServerPassword = providers.gradleProperty("NC_TEST_SERVER_PASSWORD").get()
val ncTestServerBaseUrl = providers.gradleProperty("NC_TEST_SERVER_BASEURL").get()
val ncTestTlsServerBaseUrl = providers.gradleProperty("NC_TEST_TLS_SERVER_BASEURL").orNull

android {
    namespace = "com.owncloud.android"
    testNamespace = "$namespace.test"

    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    // install this NDK version and CMake to produce smaller APKs. Build will still work if not installed
    ndkVersion = "${ndkEnv["NDK_VERSION"]}"
    externalNativeBuild {
        cmake {
            version = "${ndkEnv["CMAKE_VERSION"]}"
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }

    androidResources {
        generateLocaleConfig = true
        additionalParameters += listOf("--preferred-density", "xxxhdpi")
    }

    defaultConfig {
        applicationId = "com.nextcloud.client"
        minSdk {
            version = release(28)
        }
        targetSdk {
            version = release(36)
        }
        // mayor.minor.hotfix.increment (for increment: 01-50=Alpha / 51-89=RC / 90-99=stable)
        // xx   .xxx  .xx    .xx
        versionCode = 350020000
        versionName = "35.2.0 Alpha 51"

        buildConfigField("boolean", "CI", ciBuild.toString())
        buildConfigField("boolean", "RUNTIME_PERF_ANALYSIS", perfAnalysis.toString())

        testInstrumentationRunner = if (shotTest) {
            "com.karumi.shot.ShotTestRunner"
        } else {
            "com.nextcloud.client.TestRunner"
        }

        // arguments to be passed to functional tests
        testInstrumentationRunnerArguments += mapOf(
            "TEST_SERVER_URL" to ncTestServerBaseUrl,
            "TEST_SERVER_USERNAME" to ncTestServerUsername,
            "TEST_SERVER_PASSWORD" to ncTestServerPassword,
            "disableAnalytics" to "true"
        )
        ncTestTlsServerBaseUrl?.takeIf { it.isNotBlank() }?.let {
            testInstrumentationRunnerArguments["TEST_TLS_SERVER_URL"] = it
        }
    }

    buildTypes {
        release {
            buildConfigField("String", "NC_TEST_SERVER_DATA_STRING", "\"\"")
            ndk {
                abiFilters += allAbis
            }
        }
        debug {
            enableUnitTestCoverage = coverage
            enableAndroidTestCoverage = coverage
            optimization {
                enable = false
            }
            ndk {
                abiFilters += if (ciBuild) allAbis else localDebugAbis
            }
        }
    }

    flavorDimensions += "default"

    productFlavors {
        // used for f-droid
        register("generic") {
            applicationId = "com.nextcloud.client"
            dimension = "default"
        }

        register("gplay") {
            applicationId = "com.nextcloud.client"
            dimension = "default"
        }

        register("huawei") {
            applicationId = "com.nextcloud.client"
            dimension = "default"
        }

        register("versionDev") {
            applicationId = "com.nextcloud.android.beta"
            dimension = "default"
            versionCode = 20220322
            versionName = "20220322"
            optimization {
                enable = enableR8
            }
        }

        register("qa") {
            applicationId = "com.nextcloud.android.qa"
            dimension = "default"
            versionCode = 1
            versionName = "1"
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        animationsDisabled = true
    }

    packaging.resources {
        excludes += setOf("META-INF/LICENSE*", "META-INF/versions/9/OSGI-INF/MANIFEST*")
        pickFirsts += "MANIFEST.MF" // workaround for duplicated manifest on some dependencies
    }

    buildFeatures {
        buildConfig = true
        viewBinding = true
        aidl = true
        compose = true
        prefab = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    lint {
        abortOnError = true
        warningsAsErrors = true
        checkGeneratedSources = true
        disable += setOf(
            "MissingTranslation",
            "GradleDependency",
            "VectorPath",
            "IconMissingDensityFolder",
            "IconDensities",
            "GoogleAppIndexingWarning",
            "MissingDefaultResource",
            "InvalidPeriodicWorkRequestInterval",
            "StringFormatInvalid",
            "MissingQuantity",
            "IconXmlAndPng",
            "SelectedPhotoAccess",
            "UnsafeIntentLaunch",
            "OldTargetApi",
            "AndroidGradlePluginVersion"
        )
    }

    sourceSets {
        // Adds exported schema location as test app assets.
        named("androidTest") {
            assets.directories += "$projectDir/schemas"
        }

        conscryptFlavors.forEach { flavor ->
            named(flavor) {
                kotlin.directories += "src/conscrypt/kotlin"
            }
        }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("dagger.moduleName", project.name)
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_21
    }
}

spotless.kotlin {
    target("**/*.kt")
    ktlint()
}

detekt.config.setFrom("detekt.yml")

if (shotTest) {
    configure<ShotExtension> {
        showOnlyFailingTestsInReports = ciBuild
        // CI environment renders some shadows slightly different from local VMs
        // Add a 0.5% tolerance to account for that
        tolerance = if (ciBuild) 0.1 else 0.0
    }
}

spotbugs {
    ignoreFailures = true // should continue checking
    effort = Effort.MAX
    reportLevel = Confidence.MEDIUM
}

tasks.register<Checkstyle>("checkstyle") {
    description = "Runs Checkstyle static analysis on the Java sources to enforce the project's coding style."
    configFile = rootDir.resolve("checkstyle.xml")
    configProperties = mapOf(
        "checkstyleSuppressionsPath" to rootDir.resolve("suppressions.xml").absolutePath
    )
    source("src")
    include("**/*.java")
    exclude("**/gen/**")
    classpath = files()
}

tasks.register<Pmd>("pmd") {
    description = "Runs PMD static analysis on the Java sources to detect common programming flaws and bad practices."
    ruleSetFiles = files(rootDir.resolve("ruleset.xml"))
    ignoreFailures = true // should continue checking
    ruleSets = emptyList()

    source("src")
    include("**/*.java")
    exclude("**/gen/**")

    reports {
        xml.outputLocation = layout.buildDirectory.file("reports/pmd/pmd.xml")
        html.outputLocation = layout.buildDirectory.file("reports/pmd/pmd.html")
    }
}

tasks.withType<SpotBugsTask>().configureEach {
    val variantNameCap = name.removePrefix("spotbugs")
    val variantName = variantNameCap.replaceFirstChar { it.lowercase() }
    dependsOn("compile${variantNameCap}Sources")

    classes = fileTree(
        layout.buildDirectory.dir("intermediates/javac/$variantName/compile${variantNameCap}JavaWithJavac/classes")
    )
    excludeFilter = rootDir.resolve("scripts/analysis/spotbugs-filter.xml")

    reports.create("xml") {
        required = true
    }
    reports.create("html") {
        required = true
        outputLocation = layout.buildDirectory.file("reports/spotbugs/spotbugs.html")
        setStylesheet("fancy.xsl")
    }
}

tasks.withType<JavaCompile>().configureEach {
    // Enable Incremental Compilation
    options.isIncremental = true
}

tasks.withType<Test>().configureEach {
    // Run tests in parallel
    maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1)

    // increased logging for tests
    testLogging.events(TestLogEvent.PASSED, TestLogEvent.SKIPPED, TestLogEvent.FAILED)
}

tasks.named("check") {
    dependsOn("checkstyle", "spotbugsGplayDebug", "pmd", "lint", "spotlessKotlinCheck", "detekt")
}

val kspConfiguration = "ksp"
val kspAndroidTestConfiguration = "kspAndroidTest"
val gplayImplementationConfiguration = "gplayImplementation"
val huaweiImplementationConfiguration = "huaweiImplementation"
val qaImplementationConfiguration = "qaImplementation"
val appScanConfigurations = listOf(
    gplayImplementationConfiguration,
    huaweiImplementationConfiguration,
    qaImplementationConfiguration
)

dependencies {
    // region Nextcloud library
    implementation(libs.android.library) {
        exclude(group = "org.ogce", module = "xpp3") // unused in Android and brings wrong Junit version
    }
    // endregion

    // region Splash Screen
    implementation(libs.splashscreen)
    // endregion

    // region Jetpack Compose
    implementation(platform(libs.compose.bom))
    implementation(libs.material.icons.core)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.material3)
    implementation(libs.compose.activity)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.foundation)
    debugImplementation(libs.compose.ui.tooling)
    // endregion

    // region Media3
    implementation(libs.bundles.media3)
    // endregion

    // region Room
    implementation(libs.room.runtime)
    ksp(libs.room.compiler)
    androidTestImplementation(libs.room.testing)
    // endregion

    // region Espresso
    androidTestImplementation(libs.bundles.espresso)
    // endregion

    // region Glide
    implementation(libs.glide)
    ksp(libs.ksp)
    // endregion

    // region UI
    implementation(libs.bundles.ui)
    implementation(libs.browser)
    // endregion

    // region Worker
    implementation(libs.work.runtime)
    implementation(libs.work.runtime.ktx)
    // endregion

    // region Lifecycle
    implementation(libs.lifecycle.viewmodel.ktx)
    implementation(libs.lifecycle.process)
    implementation(libs.lifecycle.service)
    implementation(libs.lifecycle.runtime.ktx)
    // endregion

    // region JUnit
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.rules)
    androidTestImplementation(libs.runner)
    androidTestUtil(libs.orchestrator)
    androidTestImplementation(libs.test.core)
    androidTestImplementation(libs.core.ktx)
    androidTestImplementation(libs.core.testing)
    // endregion

    testImplementation(libs.kotlinx.coroutines.test)

    // region other libraries
    implementation(libs.commons.httpclient.commons.httpclient) // remove after entire switch to lib v2
    implementation(libs.jackrabbit.webdav) // remove after entire switch to lib v2
    implementation(libs.constraintlayout)
    implementation(libs.legacy.support.v4)
    implementation(libs.material)
    implementation(libs.disklrucache)
    implementation(libs.juniversalchardet) // need this version for Android <7
    compileOnly(libs.annotations)
    implementation(libs.commons.io)
    implementation(libs.eventbus)
    implementation(libs.ez.vcard)
    implementation(libs.bcpkix.jdk18on)
    implementation(libs.gson)
    implementation(libs.sectioned.recyclerview)
    implementation(libs.photoview)
    implementation(libs.android.gif.drawable)
    implementation(libs.qrcodescanner) // "com.github.blikoon:QRCodeScanner:0.1.2"
    implementation(libs.androidsvg)
    implementation(libs.annotation)
    implementation(libs.emoji.google)
    // endregion

    // region AppScan, document scanner not available on FDroid (generic) due to OpenCV binaries
    // To enable the feature for another variant, add its "<variant>Implementation" here.
    appScanConfigurations.forEach { configuration ->
        add(configuration, project(":appscan"))
    }
    // endregion

    // region SpotBugs
    spotbugsPlugins(libs.findsecbugs.plugin)
    spotbugsPlugins(libs.fb.contrib)
    // endregion

    // region Dagger
    implementation(libs.dagger)
    implementation(libs.dagger.android)
    implementation(libs.dagger.android.support)
    ksp(libs.dagger.processor)
    listOf(kspConfiguration, kspAndroidTestConfiguration).forEach { configuration ->
        add(configuration, libs.dagger.compiler)
    }
    // endregion

    // region Crypto
    conscryptFlavors.forEach { flavor ->
        add("${flavor}Implementation", libs.conscrypt.android)
    }
    implementation(libs.android.openssl)
    // endregion

    // region Library
    implementation(libs.library)
    // endregion

    // region Shimmer
    implementation(libs.loaderviewlibrary)
    // endregion

    // region Markdown rendering
    implementation(libs.bundles.markdown.rendering)
    // endregion

    // region Image cropping / rotation
    implementation(libs.android.image.cropper)
    // endregion

    // region Maps
    implementation(libs.osmdroid.android)
    // endregion

    // region iCal4j
    implementation(libs.ical4j) {
        exclude(group = "commons-logging")
    }
    // endregion

    // region LeakCanary
    if (perfAnalysis) debugImplementation(libs.leakcanary)
    // endregion

    // region Local Unit Test
    testImplementation(libs.bundles.unit.test)
    // endregion

    // region Mocking support
    androidTestImplementation(libs.bundles.mocking)
    // endregion

    // region UIAutomator
    // UIAutomator - for cross-app UI tests, and to grant screen is turned on in Espresso tests
    // androidTestImplementation("androidx.test.uiautomator:uiautomator:2.2.0"
    // fix conflict in dependencies; see http://g.co/androidstudio/app-test-app-conflict for details
    // androidTestImplementation("com.android.support:support-annotations:${supportLibraryVersion}"
    androidTestImplementation(libs.screengrab)
    // endregion

    // region Kotlin
    implementation(libs.kotlin.stdlib)
    implementation(libs.kotlinx.coroutines.core)
    // endregion

    // region Google Play dependencies, upon each update first test: new registration, receive push
    add(gplayImplementationConfiguration, libs.bundles.gplay)
    // endregion

    // region common
    implementation(libs.ui)
    implementation(libs.common.core)
    // endregion

    // region Image loading
    implementation(libs.coil)
    // endregion

    // kotlinx.serialization
    implementation(libs.kotlinx.serialization.json)

    // region transitive dependencies
    constraints {
        implementation(transitive.guava)
        implementation(transitive.jsoup)
    }
    // endregion
}
