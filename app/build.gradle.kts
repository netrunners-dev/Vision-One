plugins {
    alias(libs.plugins.android)
    alias(libs.plugins.kotlin) apply false // sets the version of the Kotlin that AGP runs
    alias(libs.plugins.compose)
}

android {
    namespace = "dev.netrunners.visionone"
    compileSdk {
        version = release(36) { minorApiLevel = 1 }
    }
    ndkVersion = "29.0.14206865"

    defaultConfig {
        applicationId = "dev.netrunners.visionone"
        minSdk = 31
        targetSdk = 36
        versionCode = 1
        versionName = "2.0.0-dev"
        ndk { abiFilters += "arm64-v8a" }
    }
    externalNativeBuild {
        ndkBuild { path = file("src/main/cpp/Android.mk") }
    }
    buildTypes {
        debug {
            // For the emulator. The AI models only run on arm64.
            ndk { abiFilters += "x86_64" }
        }
    }
    buildFeatures {
        compose = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

/** Phones set to Serbian in Cyrillic get the same texts. Android does not match them with the Latin ones by itself. */
abstract class SerbianForCyrillicPhones : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val source: RegularFileProperty

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun copy() {
        source.get().asFile.copyTo(output.file("values-sr/strings.xml").get().asFile, overwrite = true)
    }
}

val serbianForCyrillicPhones = tasks.register<SerbianForCyrillicPhones>("serbianForCyrillicPhones") {
    source = layout.projectDirectory.file("src/main/res/values-b+sr+Latn/strings.xml")
}

/** The app can update the glasses with the programs that were built before it, see ../firmware. */
abstract class GlassesPrograms : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val builds: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun copy() {
        output.get().asFile.deleteRecursively()
        for (program in builds.files.filter { it.exists() }) {
            // The numbers of the boards are in docs/protocol.md.
            val board = if (program.parentFile.name == "c3") 1 else 2
            program.copyTo(output.file("glasses/$board.bin").get().asFile)
        }
    }
}

val glassesPrograms = tasks.register<GlassesPrograms>("glassesPrograms") {
    builds.from(listOf("c3", "s3").map { "../firmware/.pio/build/$it/firmware.bin" })
}

androidComponents {
    onVariants {
        it.sources.res?.addGeneratedSourceDirectory(serbianForCyrillicPhones, SerbianForCyrillicPhones::output)
        it.sources.assets?.addGeneratedSourceDirectory(glassesPrograms, GlassesPrograms::output)
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.tooling.preview)
    debugImplementation(libs.compose.tooling)
    implementation(libs.activity.compose)
    implementation(libs.core.ktx)
    implementation(libs.lifecycle.compose)
    implementation(libs.lifecycle.service)
    implementation(libs.datastore)
    implementation(libs.coroutines)
    implementation(libs.qvac)
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}
