import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Has spike/build_libtorch_android.sh been run? The `full` flavor's JNI bridge needs it;
// `lite` never does. TorchBridge reports a clear model error at runtime if the library
// turns out to be missing, so a `full` build without it degrades rather than crashing.
val libtorchBuilt = file("../libtorch-android").isDirectory

// CMake's Android support cannot locate the NDK's unified sysroot on a non-x86_64 host,
// and it will not accept a compiler override, so build-jni-libs.sh materialises a shim NDK
// there (see README.md). Use it when it exists; on an x86_64 host the real NDK is fine.
val ndkShim = file("../.ndk-shim")

// The key every version is signed with. Android takes an update only from the same key: signed
// with another, the app has to be uninstalled first, and its data goes with it. Outside the repo;
// named by openOuraSigning in ~/.gradle/gradle.properties. Without it a release build comes out unsigned.
val signing = Properties().apply {
    providers.gradleProperty("openOuraSigning").orNull?.let(::file)
        ?.takeIf { it.exists() }?.inputStream()?.use(::load)
}

fun commits(): Int = providers.exec { commandLine("git", "rev-list", "--count", "HEAD") }
    .standardOutput.asText.get().trim().toInt()

android {
    namespace = "md.thomas.openoura"
    compileSdk = 36
    if (ndkShim.isDirectory) {
        ndkPath = ndkShim.absolutePath
        // AGP cross-checks ndkVersion against the NDK the path reports; the shim mirrors
        // this exact NDK, so pin it to match.
        ndkVersion = "28.2.13676358"
    }

    defaultConfig {
        applicationId = "md.thomas.openoura"
        minSdk = 28
        targetSdk = 36
        versionCode = commits()
        versionName = "0.6.0-hc4"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            // 64-bit only, matching the iOS arm64-only slice policy.
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    // Mirrors the iOS split between build_run.sh (model-free) and build_run_torch.sh:
    // `lite` needs nothing but the Rust core, `full` additionally needs LibTorch for
    // Android plus the decrypted .ptl models (both gitignored, absent from CI).
    flavorDimensions += "models"
    productFlavors {
        create("lite") {
            dimension = "models"
            // An id of its own: installs beside Ringpile and Open Health, never over them.
            applicationId = "io.github.yuntianlong2002.ringpile"
            versionNameSuffix = "-lite"
            // Phones, and the emulator on an Apple Silicon Mac (build-mac.sh). -Pemulator: the one in CI too.
            ndk {
                abiFilters.clear()
                abiFilters += "arm64-v8a"
                if (project.hasProperty("emulator")) abiFilters += "x86_64"
            }
        }
        create("full") {
            dimension = "models"
            // LibTorch is built for arm64-v8a only (spike/build_libtorch_android.sh), and
            // that is the ABI real phones use, so the model build targets it alone. An
            // x86_64 `full` build (emulator) would need an x86_64 LibTorch slice too.
            ndk { abiFilters.clear(); abiFilters += "arm64-v8a" }
            // Only the `full` flavor compiles the JNI torch bridge, so `lite` stays
            // buildable (and CI-able) with no LibTorch and no .ptl models present —
            // the same split as build_run.sh vs build_run_torch.sh on iOS.
            if (libtorchBuilt) {
                externalNativeBuild {
                    cmake {
                        cppFlags += listOf("-fexceptions", "-frtti", "-O2")
                        // Only this flavor defines native targets; see cpp/CMakeLists.txt.
                        arguments += listOf("-DANDROID_STL=c++_static", "-DOURA_BUILD_TORCH=ON")
                        // CMake ABIs are a separate list from ndk.abiFilters (which only
                        // unions), and LibTorch exists for arm64-v8a alone, so pin it here.
                        abiFilters.clear(); abiFilters += "arm64-v8a"
                    }
                }
            }
        }
    }

    signingConfigs {
        if (signing.containsKey("storeFile")) create("own") {
            storeFile = file(signing.getProperty("storeFile"))
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("keyPassword")
        }
    }

    buildTypes {
        // The same key where it is there, so a debug build goes over the real one and keeps its data.
        debug { signingConfigs.findByName("own")?.let { signingConfig = it } }
        release {
            signingConfig = signingConfigs.findByName("own")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // The release under another id: an app beside the real one, with its own data, key and ring.
        // Its name and its icon are in src/beta/res.
        create("beta") {
            initWith(getByName("release"))
            applicationIdSuffix = ".beta"
            versionNameSuffix = "-beta"
            matchingFallbacks += "release"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin {
        compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
    }
    buildFeatures { compose = true }

    // Numbers are written the phone's way; the tests expect the English one on any machine.
    testOptions.unitTests.all { it.jvmArgs("-Duser.language=en", "-Duser.language.format=en", "-Duser.country.format=GB") }

    // `externalNativeBuild.path` is global to the module — there is no per-flavor form —
    // so it is wired only when LibTorch has actually been built. LibTorch is a local,
    // gitignored artifact (spike/build_libtorch_android.sh), and its absence is the
    // normal state for the `lite` flavor and for CI. Without this guard, configuring
    // ANY variant would run CMake and fail on a missing LibTorch.
    if (libtorchBuilt) {
        externalNativeBuild {
            cmake {
                path = file("src/main/cpp/CMakeLists.txt")
                version = "3.22.1"
            }
        }
    }

    // liboura_core.so is produced by build-jni-libs.sh, not by Gradle.
    sourceSets["main"].jniLibs.srcDirs("src/main/jniLibs")
    // The UniFFI-generated Kotlin lives beside the app sources, checked in exactly
    // like apps/ios/generated/oura_core.swift.
    sourceSets["main"].kotlin.srcDirs("../generated")

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        // JNA ships .so for every ABI; keep only ours.
        jniLibs.useLegacyPackaging = false
    }

    lint {
        warningsAsErrors = false
        abortOnError = true
        disable += setOf("GradleDependency", "AndroidGradlePluginVersion", "OldTargetApi")
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.rules)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.health.connect)
    implementation(libs.jna) { artifact { type = "aar" } }

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
