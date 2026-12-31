/*
 * The native half of extensions: changing a method of the running app.
 *
 * Its own module because LSPlant is written as C++ modules, which need a newer
 * CMake than the audio libraries in :app are pinned to, and because LSPlant is
 * LGPL-3.0 and so stays in a library of its own that can be rebuilt or swapped.
 * Nothing here is loaded until an extension is.
 */
plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

val abis: List<String> = when {
    providers.gradleProperty("bitchordArm64Only").orNull == "true" -> listOf("arm64-v8a")
    providers.gradleProperty("rechordEmulatorX86_64Only").orNull == "true" -> listOf("x86_64")
    else -> listOf("armeabi-v7a", "arm64-v8a", "x86_64")
}

android {
    namespace = "com.music.bitchord.extension.hook"
    compileSdk = 37

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
        ndk { abiFilters += abis }
        externalNativeBuild {
            cmake {
                arguments += "-DANDROID_STL=c++_static"
                targets += "rechord_hook"
            }
        }
    }

    buildFeatures { prefab = true }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.31.6"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    // Dobby, for the handful of ART's own functions LSPlant has to hook.
    implementation("io.github.vvb2060.ndk:dobby:1.2")
    testImplementation("junit:junit:4.13.2")
}
