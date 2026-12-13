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
        versionCode = 4
        versionName = "1.1.2"
    }

    // כתובת שרת הקהילה: -PcommunityUrl=https://... בזמן הבנייה. ריקה = אין הצעת שיתוף בסוף סידור.
    defaultConfig.buildConfigField("String", "COMMUNITY_URL", "\"${project.findProperty("communityUrl") ?: ""}\"")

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
            // R8 פעיל כברירת מחדל. הסידרוּת (kotlinx.serialization) מוגנת ב-proguard-rules.pro ונבדקה על אמולטור
            // (סריקה, סידור ושחזור). לכיבוי: -Pminify=false
            isMinifyEnabled = project.findProperty("minify") != "false"
            isShrinkResources = project.findProperty("minify") != "false"
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = shared ?: signingConfigs.getByName("debug")
            (project.findProperty("appIdSuffix") as String?)?.let { applicationIdSuffix = it }
            // לבדיקות על מכשיר בלבד: מאפשר run-as כדי להגדיר העדפות בלי לנווט במסך (-Pdebuggable=true)
            if (project.findProperty("debuggable") == "true") isDebuggable = true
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
