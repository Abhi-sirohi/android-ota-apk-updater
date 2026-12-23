// Standalone build that uses the published artifacts exactly like an external project does.
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        // Local repository filled by `publishToMavenLocal -Dmaven.repo.local=…`; omit it to test
        // artifacts that are already on Maven Central.
        providers.gradleProperty("sdkRepository").orNull?.let { path -> maven(uri(path)) }
        google()
        mavenCentral()
    }
}
rootProject.name = "consumer-test"
