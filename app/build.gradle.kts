import java.io.File

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.google.devtools.ksp)
}

val sdkRootDir: File? = System.getenv("ANDROID_SDK_ROOT")?.let(::File)
    ?: System.getenv("ANDROID_HOME")?.let(::File)
val hasNdkToolchain: Boolean = sdkRootDir?.let { root ->
    val ndkDir = File(root, "ndk")
    val cmakeDir = File(root, "cmake")
    ndkDir.isDirectory && (ndkDir.listFiles()?.isNotEmpty() == true) &&
        cmakeDir.isDirectory && (cmakeDir.listFiles()?.isNotEmpty() == true)
} == true

android {
    namespace = "com.relicmp.noxora"
    compileSdk { version = release(36) { minorApiLevel = 1 } }
    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "com.relicmp.noxora"
        minSdk = 30
        targetSdk = 36
        versionCode = 2
        versionName = "1.1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        if (hasNdkToolchain) {
            externalNativeBuild {
                cmake {
                    cppFlags += listOf("-std=c++20", "-Wall", "-Wextra", "-Werror", "-fvisibility=hidden")
                    arguments += listOf("-DANDROID_STL=c++_shared")
                }
            }
        }
    }

    signingConfigs {
        create("release") {
            val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
            storeFile = file(keystorePath)
            storePassword = System.getenv("STORE_PASSWORD")
            keyAlias = "upload"
            keyPassword = System.getenv("KEY_PASSWORD")
        }
        create("debugConfig") {
            storeFile = file("${rootDir}/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isCrunchPngs = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
        debug {
            signingConfig = signingConfigs.getByName("debugConfig")
        }
    }

    if (hasNdkToolchain) {
        externalNativeBuild {
            cmake {
                path = file("src/main/cpp/CMakeLists.txt")
                version = "3.22.1"
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }

    testOptions { unitTests { isIncludeAndroidResources = true } }
    dependenciesInfo {
        includeInApk = false
        includeInBundle = true
    }
}

tasks.register("buildRustDaemon") {
    val daemonDir = rootProject.file("daemon")
    val jniLibsDir = file("src/main/jniLibs")
    doLast {
        val cargoCheck = runCatching {
            ProcessBuilder("cargo", "ndk", "--version").start().waitFor() == 0
        }.getOrDefault(false)
        if (!cargoCheck || !daemonDir.isDirectory) {
            logger.lifecycle("Skipping Rust daemon cross-compile because cargo-ndk is unavailable in this environment.")
            return@doLast
        }
        val targets = listOf(
            "arm64-v8a" to "aarch64-linux-android",
            "armeabi-v7a" to "armv7-linux-androideabi",
            "x86_64" to "x86_64-linux-android"
        )
        for ((abi, rustTriple) in targets) {
            val outDir = File(jniLibsDir, abi)
            outDir.mkdirs()
            val buildProc = ProcessBuilder(
                "cargo", "ndk", "-t", abi, "--platform", "30", "build", "--release"
            ).directory(daemonDir).inheritIO().start()
            val exitCode = buildProc.waitFor()
            if (exitCode != 0) {
                throw GradleException("Rust daemon build failed for $abi with exit code $exitCode")
            }
            val builtBin = File(daemonDir, "target/$rustTriple/release/relic_daemon")
            if (builtBin.isFile) {
                builtBin.copyTo(File(outDir, "librelic_daemon.so"), overwrite = true)
            }
        }
    }
}

tasks.matching { it.name == "preBuild" }.configureEach {
    dependsOn("buildRustDaemon")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.google.material)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.dynamicanimation)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.moshi.kotlin)
    "ksp"(libs.moshi.kotlin.codegen)
    testImplementation(libs.junit)
    testImplementation(libs.androidx.core)
    testImplementation(libs.androidx.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.runner)
}
