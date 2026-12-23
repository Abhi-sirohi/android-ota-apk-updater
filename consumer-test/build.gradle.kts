plugins {
    // Uses the Kotlin compiler bundled with AGP, which is older than the one the SDK is built with.
    id("com.android.application") version "9.5.3"
}

val sdkGroup = providers.gradleProperty("sdkGroup").get()
val sdkVersion = providers.gradleProperty("sdkVersion").get()

android {
    namespace = "com.example.consumer"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.example.consumer"
        minSdk = 28
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
}

dependencies {
    implementation("$sdkGroup:selfupdate-android:$sdkVersion")
}

// The SDK must not drag Compose into apps that do not use it.
val checkNoCompose = tasks.register("checkNoCompose") {
    val names = configurations.named("releaseRuntimeClasspath").flatMap { classpath ->
        classpath.incoming.resolutionResult.rootComponent.map { root ->
            val seen = LinkedHashSet<String>()
            fun visit(node: ResolvedComponentResult) {
                if (seen.add(node.id.displayName)) {
                    node.dependencies.filterIsInstance<ResolvedDependencyResult>().forEach { visit(it.selected) }
                }
            }
            visit(root)
            seen.toList()
        }
    }
    doLast {
        val compose = names.get().filter { it.startsWith("androidx.compose") }
        check(compose.isEmpty()) { "Unexpected Compose dependencies: $compose" }
        println(names.get().joinToString("\n"))
    }
}
tasks.named("check") { dependsOn(checkNoCompose) }
