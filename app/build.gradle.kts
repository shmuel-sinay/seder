import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// מפתח חתימה קבוע, מחוץ לריפו (~/.songsorter-keys). בלעדיו (למשל ב-CI) נבנה עם מפתח ה-debug הרגיל.
val keystoreProps = Properties().apply {
    val f = file(System.getProperty("user.home") + "/.songsorter-keys/keystore.properties")
    if (f.isFile) f.inputStream().use { load(it) }
}

android {
    namespace = "il.songsorter.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "il.songsorter"
        minSdk = 30
        targetSdk = 30
        versionCode = 2
        versionName = "1.1.0"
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

    signingConfigs {
        if (keystoreProps.getProperty("storeFile") != null) {
            create("shared") {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        val shared = signingConfigs.findByName("shared")
        debug { applicationIdSuffix = ".dev"; if (shared != null) signingConfig = shared }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = shared ?: signingConfigs.getByName("debug")
        }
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
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
