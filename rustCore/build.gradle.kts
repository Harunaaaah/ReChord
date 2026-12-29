import java.io.File
import java.util.Properties

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

val rustWorkspaceDir = rootProject.file("rust")
val generatedUniffiDir = layout.buildDirectory.dir("generated/source/uniffi/main/kotlin")
val generatedJniLibsDir = layout.buildDirectory.dir("generated/jniLibs")
val hostNativeDir = File(rustWorkspaceDir, "target/debug")

val isWindows = System.getProperty("os.name").lowercase().contains("win")
val isMac = System.getProperty("os.name").lowercase().contains("mac")
val hostLibName = when {
    isWindows -> "rechord_core.dll"
    isMac -> "librechord_core.dylib"
    else -> "librechord_core.so"
}
val cargoExe: String = run {
    val name = if (isWindows) "cargo.exe" else "cargo"
    val userCargo = File(System.getProperty("user.home"), ".cargo/bin/$name")
    if (userCargo.isFile) userCargo.absolutePath else name
}

fun resolveExtraPathEntries(): List<String> {
    val entries = mutableListOf<String>()
    val cargoBin = File(System.getProperty("user.home"), ".cargo/bin")
    if (cargoBin.isDirectory) entries += cargoBin.absolutePath
    if (isWindows) {
        val localAppData = System.getenv("LOCALAPPDATA")
        if (!localAppData.isNullOrBlank()) {
            val wingetPkgs = File(localAppData, "Microsoft/WinGet/Packages")
            if (wingetPkgs.isDirectory) {
                wingetPkgs.listFiles()
                    ?.firstOrNull { it.name.startsWith("BrechtSanders.WinLibs") }
                    ?.let { pkg ->
                        val mingwBin = File(pkg, "mingw64/bin")
                        if (mingwBin.isDirectory) entries += mingwBin.absolutePath
                    }
            }
        }
    }
    return entries
}

fun augmentedPath(): String {
    val current = System.getenv("PATH").orEmpty()
    val extra = resolveExtraPathEntries()
    return (extra + current).filter { it.isNotBlank() }.joinToString(File.pathSeparator)
}

fun resolveAndroidNdkDir(): File? {
    val localProps = Properties().apply {
        val f = rootProject.file("local.properties")
        if (f.isFile) f.inputStream().use(::load)
    }
    val sdkPath = localProps.getProperty("sdk.dir")?.trim()
        ?: System.getenv("ANDROID_HOME")
        ?: System.getenv("ANDROID_SDK_ROOT")
    if (!sdkPath.isNullOrBlank()) {
        val preferred = File(sdkPath, "ndk/27.0.12077973")
        if (preferred.isDirectory) return preferred
    }
    val envNdk = System.getenv("ANDROID_NDK_HOME") ?: System.getenv("ANDROID_NDK_ROOT")
    if (!envNdk.isNullOrBlank() && File(envNdk).isDirectory) return File(envNdk)
    if (!sdkPath.isNullOrBlank()) {
        val ndkRoot = File(sdkPath, "ndk")
        if (ndkRoot.isDirectory) {
            return ndkRoot.listFiles()?.filter { it.isDirectory }?.maxByOrNull { it.name }
        }
    }
    return null
}

val buildRustHostLib by tasks.registering(Exec::class) {
    group = "rust"
    description = "Builds host rechord_core shared library for UniFFI bindgen and JVM unit tests."
    workingDir = rustWorkspaceDir
    inputs.files(fileTree(rustWorkspaceDir) {
        include(
            "Cargo.toml",
            "Cargo.lock",
            "rust-toolchain.toml",
            ".cargo/config.toml",
            "crates/**/Cargo.toml",
            "crates/**/src/**",
        )
    })
    outputs.file(File(hostNativeDir, hostLibName))
    environment("PATH", augmentedPath())
    commandLine(cargoExe, "build", "-p", "rechord-ffi", "--lib")
}

val generateUniffiKotlinBindings by tasks.registering(Exec::class) {
    group = "rust"
    description = "Generates Kotlin UniFFI bindings from the compiled host rechord_core library."
    dependsOn(buildRustHostLib)
    workingDir = rustWorkspaceDir
    inputs.file(File(hostNativeDir, hostLibName))
    outputs.dir(generatedUniffiDir)
    environment("PATH", augmentedPath())
    doFirst {
        generatedUniffiDir.get().asFile.mkdirs()
    }
    commandLine(
        cargoExe,
        "run",
        "-p",
        "rechord-ffi",
        "--features",
        "bindgen",
        "--bin",
        "uniffi-bindgen",
        "--",
        "generate",
        "--library",
        File(hostNativeDir, hostLibName).absolutePath,
        "--language",
        "kotlin",
        "--out-dir",
        generatedUniffiDir.get().asFile.absolutePath,
    )
}

val rustAndroidAbis: List<String> = when {
    providers.gradleProperty("bitchordArm64Only").orNull == "true" -> listOf("arm64-v8a")
    providers.gradleProperty("rechordEmulatorX86_64Only").orNull == "true" -> listOf("x86_64")
    else -> listOf("armeabi-v7a", "arm64-v8a", "x86_64")
}

val buildRustAndroidJniLibs by tasks.registering(Exec::class) {
    group = "rust"
    description = "Cross-compiles librechord_core.so for Android ABIs via cargo-ndk."
    workingDir = rustWorkspaceDir
    inputs.files(fileTree(rustWorkspaceDir) {
        include(
            "Cargo.toml",
            "Cargo.lock",
            "rust-toolchain.toml",
            ".cargo/config.toml",
            "crates/**/Cargo.toml",
            "crates/**/src/**",
        )
    })
    inputs.property("abis", rustAndroidAbis.joinToString(","))
    outputs.dir(generatedJniLibsDir)
    environment("PATH", augmentedPath())
    doFirst {
        val ndkDir = resolveAndroidNdkDir()
            ?: throw GradleException("Android NDK not found. Install NDK 27.0.12077973 or set ANDROID_NDK_HOME.")
        environment("ANDROID_NDK_HOME", ndkDir.absolutePath)
        val outDir = generatedJniLibsDir.get().asFile
        if (outDir.exists()) outDir.deleteRecursively()
        outDir.mkdirs()
    }
    val args = mutableListOf(cargoExe, "ndk")
    for (abi in rustAndroidAbis) {
        args += listOf("-t", abi)
    }
    args += listOf(
        "--platform", "26",
        "-o", generatedJniLibsDir.get().asFile.absolutePath,
        "build",
        "--release",
        "-p", "rechord-ffi",
        "--lib",
    )
    commandLine(args)
}

android {
    namespace = "com.music.bitchord.rust"
    compileSdk = 37

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }

    sourceSets {
        getByName("main") {
            java.srcDir(generatedUniffiDir)
            jniLibs.srcDir(generatedJniLibsDir)
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.all { test ->
            test.dependsOn(buildRustHostLib)
            val libPath = hostNativeDir.absolutePath
            val existingJavaLib = System.getProperty("java.library.path").orEmpty()
            test.systemProperty("jna.library.path", libPath)
            test.systemProperty(
                "java.library.path",
                if (existingJavaLib.isBlank()) libPath else "$libPath${File.pathSeparator}$existingJavaLib",
            )
            test.environment("PATH", augmentedPath())
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

tasks.configureEach {
    if (name == "preBuild" || (name.startsWith("compile") && name.endsWith("Kotlin"))) {
        dependsOn(generateUniffiKotlinBindings)
    }
    if (name.startsWith("merge") && name.endsWith("JniLibFolders")) {
        dependsOn(buildRustAndroidJniLibs)
    }
}

dependencies {
    implementation("net.java.dev.jna:jna:5.17.0@aar")
    testImplementation("net.java.dev.jna:jna:5.17.0")
    testImplementation("junit:junit:4.13.2")
}
