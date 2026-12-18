import java.io.File
import javax.inject.Inject
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.aboutlibraries)
}

abstract class CargoBuild @Inject constructor(private val execOps: ExecOperations) : DefaultTask() {
    @get:InputDirectory
    abstract val nativeDir: DirectoryProperty

    @get:Input
    abstract val cargoArgs: ListProperty<String>

    @get:Input
    abstract val profileDir: Property<String>

    @get:Input
    abstract val ndkHome: Property<String>

    @get:Input
    abstract val minSdk: Property<Int>

    @get:Input
    abstract val abis: MapProperty<String, String>

    @get:Internal
    abstract val cargoTargetDir: DirectoryProperty

    @get:OutputDirectory
    abstract val jniLibsDir: DirectoryProperty

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun build() {
        val toolchain = File(ndkHome.get(), "toolchains/llvm/prebuilt/linux-x86_64/bin")
        val targetDir = cargoTargetDir.get().asFile
        abis.get().forEach { (abi, triple) ->
            val key = triple.replace('-', '_')
            val upper = key.uppercase()
            val ndkTriple = triple.replace("armv7-linux-androideabi", "armv7a-linux-androideabi")
            val linker = File(toolchain, "$ndkTriple${minSdk.get()}-clang").path
            val env = mapOf(
                "ANDROID_NDK_HOME" to ndkHome.get(),
                "CARGO_BUILD_JOBS" to "2",
                "CARGO_TARGET_DIR" to targetDir.path,
                "CARGO_TARGET_${upper}_LINKER" to linker,
                "CARGO_TARGET_${upper}_RUSTFLAGS" to "-C link-arg=-Wl,-z,max-page-size=16384",
                "CC_$key" to linker,
                "CXX_$key" to "$linker++",
                "AR_$key" to File(toolchain, "llvm-ar").path,
            )
            execOps.exec {
                workingDir = nativeDir.get().asFile
                environment(env)
                commandLine(listOf("cargo", "build", "-p", "spectra-android", "--target", triple) + cargoArgs.get())
            }
            val built = File(targetDir, "$triple/${profileDir.get()}/libspectra_android.so")
            val destination = File(jniLibsDir.get().asFile, abi)
            destination.mkdirs()
            built.copyTo(File(destination, "libspectra_android.so"), overwrite = true)
        }
    }
}

val ndkVersionName = "28.2.13676358"
val ndkHomeDefault: String = System.getenv("ANDROID_NDK_HOME")
    ?: File(System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT") ?: "", "ndk/$ndkVersionName").path
val rustAbis = mapOf(
    "arm64-v8a" to "aarch64-linux-android",
    "armeabi-v7a" to "armv7-linux-androideabi",
    "x86_64" to "x86_64-linux-android",
)
val nativeProjectDir = rootProject.layout.projectDirectory.dir("native")
val rustJniDir = layout.buildDirectory.dir("generated/rustJniLibs")

val cargoDebug = tasks.register<CargoBuild>("cargoBuildDebug") {
    group = "build"
    description = "Compiles the Spectra core for debug builds"
    nativeDir.set(nativeProjectDir)
    cargoArgs.set(emptyList<String>())
    profileDir.set("debug")
    ndkHome.set(ndkHomeDefault)
    minSdk.set(28)
    abis.set(rustAbis)
    cargoTargetDir.set(layout.buildDirectory.dir("rust-target"))
    jniLibsDir.set(rustJniDir)
}

val cargoRelease = tasks.register<CargoBuild>("cargoBuildRelease") {
    group = "build"
    description = "Compiles the Spectra core for release builds"
    nativeDir.set(nativeProjectDir)
    cargoArgs.set(listOf("--release"))
    profileDir.set("release")
    ndkHome.set(ndkHomeDefault)
    minSdk.set(28)
    abis.set(rustAbis)
    cargoTargetDir.set(layout.buildDirectory.dir("rust-target"))
    jniLibsDir.set(rustJniDir)
}

tasks.matching { it.name == "mergeDebugJniLibFolders" }.configureEach {
    dependsOn(cargoDebug)
}

tasks.matching { it.name == "mergeReleaseJniLibFolders" }.configureEach {
    dependsOn(cargoRelease)
}

android {
    namespace = "org.spectra.app"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }
    ndkVersion = ndkVersionName

    defaultConfig {
        applicationId = "org.spectra.app"
        minSdk = 28
        targetSdk = 37
        versionCode = 2
        versionName = "0.1.35-alpha"
        ndk {
            abiFilters.addAll(rustAbis.keys)
        }
    }

    signingConfigs {
        create("release") {
            System.getenv("SPECTRA_KEYSTORE")?.let { path ->
                storeFile = file(path)
                storePassword = System.getenv("SPECTRA_STORE_PASSWORD")
                keyAlias = System.getenv("SPECTRA_KEY_ALIAS")
                keyPassword = System.getenv("SPECTRA_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            if (System.getenv("SPECTRA_KEYSTORE") != null) {
                signingConfig = signingConfigs.getByName("release")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    sourceSets {
        getByName("main") {
            jniLibs.directories.add(rustJniDir.get().asFile.absolutePath)
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

aboutLibraries {
    export {
        prettyPrint = false
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.coil.compose)
    implementation(libs.coil.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.aboutlibraries.core)
}
