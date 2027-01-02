import java.util.Base64

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// Baloo Da 2 (Bengali subset, profile-note Bangla text): the GitHub
// connector cannot push binary files, so the TTFs live in git as
// app/baloo_da_2_*.ttf.b64 and materialize into res/font here when
// absent (fresh CI checkout), same pattern as the CI keystore below.
for (name in listOf("baloo_da_2_regular", "baloo_da_2_bold")) {
    val ttf = file("src/main/res/font/$name.ttf")
    if (!ttf.exists()) {
        val b64 = file("$name.ttf.b64")
        if (b64.exists()) {
            ttf.parentFile.mkdirs()
            ttf.writeBytes(Base64.getMimeDecoder().decode(b64.readText()))
        }
    }
}

android {
    namespace = "com.trigco.nitrogen"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.trigco.nitrogen"
        minSdk = 26
        targetSdk = 35
        // Split-APK versioning: base code 31 for v0.8.20, per-ABI
        // versionCode = base*10+digit (armeabi-v7a=1, arm64-v8a=2) so
        // each ABI's APK updates over its own previous build
        // (arm32=411, arm64=412 for v0.8.30). Next release: bump base
        // by 1 and versionName.
        // CI passes -Pabi=...; default is arm64-v8a.
        val baseVersionCode = 104
        val abi = project.findProperty("abi") as String? ?: "arm64-v8a"
        val abiDigit = when (abi) {
            "armeabi-v7a" -> 1
            "arm64-v8a" -> 2
            else -> throw GradleException(
                "Unknown -Pabi='$abi'. Supported: armeabi-v7a, arm64-v8a"
            )
        }
        versionCode = baseVersionCode * 10 + abiDigit
        versionName = "0.8.93"
        // App strings are hardcoded EN/BN; drop library locales.
        resConfigs("en")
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
        // Dedicated CI signing key (v0.8.11, owner-approved): committed
        // at repo root so the CI certificate is stable forever — the
        // old cached debug keystore could rotate on cache eviction and
        // break in-app updates. CI-only key, password below is not a
        // real secret (like the Android debug password); it is NOT the
        // production keystore, which never enters git or CI.
        create("ci") {
            // The GitHub connector cannot push binary files, so the
            // keystore also lives in git as ci-signing.keystore.b64
            // (same bytes, base64 text). Materialize it here when the
            // binary is absent (fresh CI checkout); a real
            // ci-signing.keystore, when present, takes precedence.
            val ciKeystore = rootProject.file("ci-signing.keystore")
            if (!ciKeystore.exists()) {
                val b64 = rootProject.file("ci-signing.keystore.b64")
                if (b64.exists()) {
                    ciKeystore.writeBytes(
                        Base64.getMimeDecoder()
                            .decode(b64.readText()),
                    )
                }
            }
            storeFile = ciKeystore
            storePassword = "nitrogen-ci"
            keyAlias = "nitrogen-ci"
            keyPassword = "nitrogen-ci"
        }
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
                // No production keystore (CI / local verification): sign
                // release with the committed CI key. Installs over
                // previous ci-signed builds forever (stable cert); will
                // NOT install over production- or debug-signed builds
                // (one-time uninstall when switching channels).
                signingConfig = signingConfigs.getByName("ci")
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
        resources {
            // OpenVPN2 executable assets from the AAR must not ride
            // in the APK (see jniLibs exclude below).
            excludes += "assets/pie_openvpn*"
            excludes += "**/pie_openvpn*"
            excludes += "pie_openvpn*"
        }
        jniLibs {
            // Compress native libs inside the APK: much smaller download,
            // extracted at install time.
            useLegacyPackaging = true
            // OpenVPN engine is on-demand (downloaded once, SHA-
            // verified): libovpn3.so must NOT ride in the APK, or it
            // grows ~2.6 MB and the download design is pointless.
            // Only SWIG Java classes from the AAR ship.
            // (packaging.resources.excludes does NOT apply to
            // jniLibs — v0.8.48 first CI APK proved it at 10.09 MB.)
            // libovpn3.so ships in APK (built-in engine v0.8.50)
        }
    }
    androidResources {
        // Drop OpenVPN2 executable assets from the tim06 AAR.
        ignoreAssetsPattern =
            "!.svn:!.git:!.ds_store:!*.scc:.*:!CVS:!thumbs.db:" +
            "!picasa.ini:!*~:pie_openvpn*"
    }
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(files("libs/vaydns.aar"))
    // OpenVPN3 SWIG ClientAPI classes only (v0.8.48). Native lib is
    // excluded above and downloaded on demand; tim06's own
    // OpenVPNService is removed in the manifest — Nitrogen hosts
    // the core inside its single VpnService.
    implementation("io.github.tim06:openvpn:1.1.3") {
        exclude(group = "com.android.support")
        exclude(group = "androidx.appcompat")
        exclude(group = "com.google.android.material")
    }
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.core.splashscreen)
    implementation("com.google.android.play:integrity:1.4.0")
    // SSH engine (Kotlin): JSch mwiede fork, zero transitive
    // deps, ~0.22 MB compressed dex. Ed25519 comes from our
    // pure-Kotlin provider (Android has no Java-15 EdDSA and
    // BouncyCastle would cost multi-MB).
    implementation("com.github.mwiede:jsch:2.28.10")
    testImplementation(libs.junit)
}
