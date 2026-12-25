plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val releaseKeystorePath = providers.environmentVariable("RELEASE_KEYSTORE_PATH").orNull
val releaseStorePassword = providers.environmentVariable("RELEASE_KEYSTORE_PASSWORD").orNull
val releaseKeyAlias = providers.environmentVariable("RELEASE_KEY_ALIAS").orNull
val releaseKeyPassword = providers.environmentVariable("RELEASE_KEY_PASSWORD").orNull
val missingReleaseSigningValues = mapOf(
    "RELEASE_KEYSTORE_PATH" to releaseKeystorePath,
    "RELEASE_KEYSTORE_PASSWORD" to releaseStorePassword,
    "RELEASE_KEY_ALIAS" to releaseKeyAlias,
    "RELEASE_KEY_PASSWORD" to releaseKeyPassword,
).filterValues { it.isNullOrBlank() }.keys

android {
    namespace = "app.zhuiju.nativeapp"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.zhuiju.nativeapp"
        minSdk = 26
        targetSdk = 35
        versionCode = providers.gradleProperty("versionCode").orElse("42").get().toInt()
        versionName = providers.gradleProperty("versionName").orElse("0.1.42-beta").get()
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        val tmdbBaseUrl = providers.gradleProperty("tmdbBaseUrl")
            .orElse(providers.environmentVariable("TMDB_BASE_URL"))
            .orElse("https://proxy.942695.xyz/tmdb").get()
        val tmdbToken = providers.gradleProperty("tmdbAccessToken")
            .orElse(providers.environmentVariable("TMDB_ACCESS_TOKEN")).orElse("").get()
        val tmdbDirectApiKey = providers.gradleProperty("tmdbDirectApiKey")
            .orElse(providers.environmentVariable("TMDB_DIRECT_API_KEY")).orElse("").get()
        buildConfigField("String", "TMDB_BASE_URL", "\"${tmdbBaseUrl.quoteBuildConfig()}\"")
        buildConfigField("String", "TMDB_ACCESS_TOKEN", "\"${tmdbToken.quoteBuildConfig()}\"")
        buildConfigField("String", "TMDB_DIRECT_API_KEY", "\"${tmdbDirectApiKey.quoteBuildConfig()}\"")
    }

    signingConfigs {
        create("release") {
            if (missingReleaseSigningValues.isEmpty()) {
                storeFile = file(releaseKeystorePath!!)
                storePassword = releaseStorePassword!!
                keyAlias = releaseKeyAlias!!
                keyPassword = releaseKeyPassword!!
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("release")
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
    }
}

gradle.taskGraph.whenReady(object : org.gradle.api.Action<org.gradle.api.execution.TaskExecutionGraph> {
    override fun execute(taskGraph: org.gradle.api.execution.TaskExecutionGraph) {
    val releaseBuildRequested = taskGraph.allTasks.any { task ->
        task.project == project && task.name in setOf("assembleRelease", "bundleRelease")
    }
    if (releaseBuildRequested) {
        if (missingReleaseSigningValues.isNotEmpty()) {
            throw GradleException(
                "Release builds require RELEASE_KEYSTORE_PATH, RELEASE_KEYSTORE_PASSWORD, " +
                    "RELEASE_KEY_ALIAS, and RELEASE_KEY_PASSWORD. Missing: ${missingReleaseSigningValues.joinToString()}.",
            )
        }
        if (!file(releaseKeystorePath!!).isFile) {
            throw GradleException("Release signing keystore was not found at RELEASE_KEYSTORE_PATH.")
        }
    }
    }
})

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
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.github.kyant0:backdrop:1.0.4")
    implementation("com.google.code.gson:gson:2.13.1")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    testImplementation(platform("androidx.compose:compose-bom:2025.05.00"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("org.robolectric:robolectric:4.14.1")
}

fun String.quoteBuildConfig(): String = replace("\\", "\\\\").replace("\"", "\\\"")
