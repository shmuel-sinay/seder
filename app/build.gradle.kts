plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "il.songsorter.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "il.songsorter"
        minSdk = 30
        targetSdk = 30
        versionCode = 1
        versionName = "1.0"
    }

    flavorDimensions += "net"
    productFlavors {
        // גרסה בלי הרשאת אינטרנט בכלל (מתאימה למכשירים חסומים). תרומה רק דרך קובץ.
        create("offline") { dimension = "net"; buildConfigField("boolean", "ONLINE", "false") }
        // אותה אפליקציה + שליחה אופציונלית של תרומות לציבור, בהסכמה מפורשת.
        create("online") { dimension = "net"; applicationIdSuffix = ".online"; versionNameSuffix = "-online"; buildConfigField("boolean", "ONLINE", "true") }
    }

    buildFeatures { compose = true; buildConfig = true }
    sourceSets["main"].assets.srcDir("../core/src/main/resources")

    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

    buildTypes {
        release { isMinifyEnabled = false; signingConfig = signingConfigs.getByName("debug") }
    }
    lint { abortOnError = false }
}

dependencies {
    implementation(project(":core"))
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    val bom = platform("androidx.compose:compose-bom:2025.09.00")
    implementation(bom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
