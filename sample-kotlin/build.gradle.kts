plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val sampleId = "io.selfupdate.sample.kotlin"

android {
    namespace = sampleId
    compileSdk = 37

    defaultConfig {
        applicationId = sampleId
        minSdk = 28
        targetSdk = 36
        // Build an "update" with: ./gradlew :sample-kotlin:assembleDebug -PsampleVersion=2
        versionCode = providers.gradleProperty("sampleVersion").getOrElse("1").toInt()
        versionName = "$versionCode.0"
        // 10.0.2.2 is the development machine as seen from the Android emulator.
        val server = providers.gradleProperty("sampleServer").getOrElse("http://10.0.2.2:8000")
        buildConfigField("String", "UPDATE_URL", "\"$server/api/v1/releases/latest?appId=$sampleId\"")
    }
    buildTypes {
        release {
            // Shows that the SDK needs no extra R8 rules. A real app must use its own signing key.
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    buildFeatures {
        buildConfig = true
        compose = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(project(":selfupdate-compose"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.androidx.activity.compose)
}
