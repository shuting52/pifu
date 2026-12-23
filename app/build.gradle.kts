plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Permanent release signing for 淑婷制作机 (shuting.top.pifu).
// Keystore: /workspace/.tools/ime-skin-maker-release.jks (NEVER committed).
// Values come from environment variables (CI secrets) or the gitignored
// signing.env file at the repo root (local builds).
val signingEnv: Map<String, String> = run {
    val out = LinkedHashMap<String, String>()
    val f = rootProject.file("signing.env")
    if (f.exists()) {
        f.readLines().forEach { line ->
            val t = line.trim()
            if (t.isNotEmpty() && !t.startsWith("#") && t.contains("=")) {
                val i = t.indexOf('=')
                out[t.substring(0, i).trim()] = t.substring(i + 1).trim()
            }
        }
    }
    out
}
fun signingValue(name: String): String? =
    System.getenv(name)?.takeIf { it.isNotBlank() }
        ?: signingEnv[name]?.takeIf { it.isNotBlank() }
        ?: (project.findProperty(name) as String?)?.takeIf { it.isNotBlank() }

val releaseStorePath: String? = signingValue("SKINMAKER_SIGNING_KEYSTORE_PATH")
val releaseStorePassword: String? = signingValue("SKINMAKER_SIGNING_STORE_PASSWORD")
val releaseKeyAlias: String? = signingValue("SKINMAKER_SIGNING_KEY_ALIAS")
val releaseKeyPassword: String? = signingValue("SKINMAKER_SIGNING_KEY_PASSWORD")
val hasReleaseKeystore: Boolean =
    !releaseStorePath.isNullOrEmpty() && !releaseStorePassword.isNullOrEmpty() && file(releaseStorePath).exists()

android {
    namespace = "shuting.top.pifu"
    compileSdk = 34

    defaultConfig {
        applicationId = "shuting.top.pifu"
        minSdk = 26
        targetSdk = 34
        versionCode = 2
        versionName = "0.1.1"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }

    signingConfigs {
        create("release") {
            if (hasReleaseKeystore) {
                storeFile = file(releaseStorePath!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias ?: "skinsmith"
                keyPassword = releaseKeyPassword ?: releaseStorePassword
                storeType = "JKS"
            }
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = false
            // v0.1.1: keep rules are in place for a future R8-enabled build
            // (security-crypto / Tink, OkHttp, org.json, Compose keep everything needed).
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = if (hasReleaseKeystore) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
}
