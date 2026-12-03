pluginManagement {
    val localMirror = System.getenv("ZHUJU_MAVEN_MIRROR")?.trimEnd('/')
    repositories {
        if (localMirror == null) {
            google()
            mavenCentral()
            gradlePluginPortal()
        } else {
            maven { url = uri("$localMirror/google"); isAllowInsecureProtocol = true }
            maven { url = uri("$localMirror/central"); isAllowInsecureProtocol = true }
            maven { url = uri("$localMirror/plugins"); isAllowInsecureProtocol = true }
        }
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    val localMirror = System.getenv("ZHUJU_MAVEN_MIRROR")?.trimEnd('/')
    repositories {
        if (localMirror == null) {
            google()
            mavenCentral()
        } else {
            maven { url = uri("$localMirror/google"); isAllowInsecureProtocol = true }
            maven { url = uri("$localMirror/central"); isAllowInsecureProtocol = true }
        }
    }
}

rootProject.name = "ZhuijuNative"
include(":app")