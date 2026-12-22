import java.security.MessageDigest
import java.util.zip.ZipFile
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.kapt")
}
android {
    namespace = "ru.planner.standalone"
    compileSdk = 35
    defaultConfig {
        applicationId = "ru.planner.android"
        minSdk = 28
        targetSdk = 35
        versionCode = 17
        versionName = "1.2.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("androidx.biometric:biometric:1.1.0")
    // Biometric 1.1.0 otherwise pulls Fragment 1.2.5, whose legacy request-code
    // validator rejects ActivityResultRegistry's runtime permission/activity requests.
    implementation("androidx.fragment:fragment:1.8.6")
    implementation("org.jsoup:jsoup:1.18.3")
    testImplementation("org.json:json:20240303")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    kapt("androidx.room:room-compiler:2.6.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation(platform("androidx.compose:compose-bom:2024.12.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}


// Reassemble the original, verified user-supplied archive at build time.
// This keeps all JPEGs as normal offline assets in the APK without relying on a network download.
abstract class PrepareChesterPhotos : DefaultTask() {
    @get:InputFiles
    abstract val photoParts: ConfigurableFileCollection
    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun prepare() {
        val parts = photoParts.files.sortedBy { it.name }
        check(parts.map { it.name } == (0 until 21).map { "part-%02d.bin".format(it) }) {
            "Chester photo archive is incomplete"
        }
        val archive = temporaryDir.resolve("chester-photos.zip")
        val digest = MessageDigest.getInstance("SHA-256")
        archive.outputStream().buffered().use { output ->
            parts.forEach { part ->
                part.inputStream().buffered().use { input ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                    }
                }
            }
        }
        check(digest.digest().joinToString("") { "%02x".format(it) } == "36e82648951f80038f2456d45083117cbe30e3f7840b427065b086dfdd4ddc2c") {
            "Chester photo archive checksum mismatch"
        }
        val destination = outputDirectory.get().asFile
        destination.deleteRecursively()
        val photos = destination.resolve("chester/photos").apply { mkdirs() }
        val verifiedName = Regex("^photos/(chester-[0-9]{3}(?:-step-[0-9]{2})?\\.jpg)$")
        val imported = mutableSetOf<String>()
        ZipFile(archive).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val name = verifiedName.matchEntire(entry.name)?.groupValues?.get(1) ?: continue
                check(imported.add(name)) { "Duplicate Chester photo: $name" }
                zip.getInputStream(entry).use { input ->
                    photos.resolve(name).outputStream().use { output -> input.copyTo(output) }
                }
            }
        }
        check(imported.count { "-step-" !in it } == 123 && imported.count { "-step-" in it } == 454) {
            "Unexpected Chester photo count"
        }
    }
}
androidComponents.onVariants { variant ->
    val prepareChesterPhotoAssets = tasks.register<PrepareChesterPhotos>(
        "prepare" + variant.name.replaceFirstChar { it.uppercase() } + "ChesterPhotoAssets"
    ) {
        photoParts.from(fileTree("chester-photo-pack") { include("part-*.bin") })
        outputDirectory.set(layout.buildDirectory.dir("generated/chester-assets/" + variant.name))
    }
    variant.sources.assets?.addGeneratedSourceDirectory(prepareChesterPhotoAssets, PrepareChesterPhotos::outputDirectory)
}
