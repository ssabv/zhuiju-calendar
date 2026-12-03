plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val screenshotOutput = providers.gradleProperty("screenshotOutput").orElse("docs/screenshots").get()

android {
    namespace = "app.zhuiju.nativeapp"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.zhuiju.nativeapp"
        minSdk = 26
        targetSdk = 35
        versionCode = providers.gradleProperty("versionCode").orElse("29").get().toInt()
        versionName = providers.gradleProperty("versionName").orElse("0.1.29").get()
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        val tmdbBaseUrl = providers.gradleProperty("tmdbBaseUrl")
            .orElse(providers.environmentVariable("TMDB_BASE_URL"))
            .orElse("https://api.themoviedb.org/3").get()
        val tmdbToken = providers.gradleProperty("tmdbAccessToken")
            .orElse(providers.environmentVariable("TMDB_ACCESS_TOKEN")).orElse("").get()
        val tvdbBaseUrl = providers.gradleProperty("tvdbBaseUrl")
            .orElse(providers.environmentVariable("TVDB_BASE_URL"))
            .orElse("https://api4.thetvdb.com/v4").get()
        val tvdbApiKey = providers.gradleProperty("tvdbApiKey")
            .orElse(providers.environmentVariable("TVDB_API_KEY")).orElse("").get()
        buildConfigField("String", "TMDB_BASE_URL", "\"${tmdbBaseUrl.quoteBuildConfig()}\"")
        buildConfigField("String", "TMDB_ACCESS_TOKEN", "\"${tmdbToken.quoteBuildConfig()}\"")
        buildConfigField("String", "TVDB_BASE_URL", "\"${tvdbBaseUrl.quoteBuildConfig()}\"")
        buildConfigField("String", "TVDB_API_KEY", "\"${tvdbApiKey.quoteBuildConfig()}\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.systemProperty("zhuiju.screenshot.output", rootProject.file(screenshotOutput).absolutePath)
            it.systemProperty("roborazzi.test.record", "true")
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.05.00"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.datastore:datastore-preferences:1.1.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("io.github.kyant0:backdrop:1.0.4")
    implementation("com.google.code.gson:gson:2.13.1")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    testImplementation(platform("androidx.compose:compose-bom:2025.05.00"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.80.0")
}

tasks.register("renderScreenshots") {
    group = "verification"
    description = "Renders the home, discover, and calendar screenshots on the JVM."
    dependsOn("testDebugUnitTest")
}

afterEvaluate {
    tasks.named<org.gradle.api.tasks.testing.Test>("testDebugUnitTest") {
        outputs.dir(rootProject.file(screenshotOutput))
        if (project.hasProperty("screenshots")) {
            filter { includeTestsMatching("app.zhuiju.nativeapp.ui.AppScreenshotTest") }
        } else {
            filter { excludeTestsMatching("app.zhuiju.nativeapp.ui.AppScreenshotTest") }
        }
    }
}

fun String.quoteBuildConfig(): String = replace("\\", "\\\\").replace("\"", "\\\"")
