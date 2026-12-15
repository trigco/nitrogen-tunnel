plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.trigco.nitrogen"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.trigco.nitrogen"
        minSdk = 26
        targetSdk = 35
        // Split-APK versioning: base code 21 for v0.8.10, per-ABI
        // versionCode = base*10+digit (armeabi-v7a=1, arm64-v8a=2) so
        // each ABI's APK updates over its own previous build
        // (arm32=211, arm64=212). Next release: bump base to 22
        // (=> 221/222) and versionName.
        // CI passes -Pabi=...; default is arm64-v8a.
        val baseVersionCode = 21
        val abi = project.findProperty("abi") as String? ?: "arm64-v8a"
        val abiDigit = when (abi) {
            "armeabi-v7a" -> 1
            "arm64-v8a" -> 2
            else -> throw GradleException(
                "Unknown -Pabi='$abi'. Supported: armeabi-v7a, arm64-v8a"
            )
        }
        versionCode = baseVersionCode * 10 + abiDigit
        versionName = "0.8.10"
        buildConfigField("String", "ABI", "\"$abi\"")
        ndk {
            abiFilters += abi
        }
    }

    // Stable signing for in-app updates: when the nitrogen.* gradle
    // properties point at a keystore, sign BOTH debug and release with
    // it so every build installs over the previous one. The keystore
    // and passwords live outside git (gradle.properties / CI secrets).
    // Without the properties, the default debug signing is kept.
    val nitrogenKeystore = (project.findProperty("nitrogen.keystore") as String?)
        ?.let { rootProject.file(it) }
        ?.takeIf { it.exists() }
    signingConfigs {
        if (nitrogenKeystore != null) {
            create("nitrogen") {
                storeFile = nitrogenKeystore
                storePassword = project.findProperty("nitrogen.keystorePassword") as String?
                keyAlias = project.findProperty("nitrogen.keyAlias") as String?
                keyPassword = project.findProperty("nitrogen.keyPassword") as String?
            }
        }
    }

    buildTypes {
        debug {
            if (nitrogenKeystore != null) {
                signingConfig = signingConfigs.getByName("nitrogen")
            }
        }
        release {
            if (nitrogenKeystore != null) {
                signingConfig = signingConfigs.getByName("nitrogen")
            } else {
                // No production keystore (e.g. CI): sign release with the
                // debug key so the APK is installable for testing. This
                // build will NOT install over a production-signed build.
                signingConfig = signingConfigs.getByName("debug")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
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
        jniLibs {
            // Compress native libs inside the APK: much smaller download,
            // extracted at install time.
            useLegacyPackaging = true
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(files("libs/vaydns.aar"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.core.splashscreen)
    testImplementation(libs.junit)
}
