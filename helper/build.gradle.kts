import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.KeyStore
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { b -> "%02x".format(b) }

fun normalizeZipArchive(zipPath: File) {
    val entries = mutableListOf<Pair<String, ByteArray>>()
    ZipFile(zipPath).use { zf ->
        val enum = zf.entries()
        while (enum.hasMoreElements()) {
            val entry = enum.nextElement()
            if (!entry.isDirectory) {
                entries.add(entry.name to zf.getInputStream(entry).readBytes())
            }
        }
    }
    entries.sortBy { it.first }
    val dosTime = 0
    val dosDate = ((2026 - 1980) shl 9) or (1 shl 5) or 1

    fun putU16(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
    }
    fun putU32(out: ByteArrayOutputStream, v: Long) {
        out.write((v and 0xFF).toInt())
        out.write(((v ushr 8) and 0xFF).toInt())
        out.write(((v ushr 16) and 0xFF).toInt())
        out.write(((v ushr 24) and 0xFF).toInt())
    }

    data class WrittenEntry(
        val nameBytes: ByteArray,
        val method: Int,
        val crc: Long,
        val compSize: Long,
        val uncompSize: Long,
        val localHeaderOffset: Long,
    )

    val archive = ByteArrayOutputStream()
    val cdRecords = mutableListOf<WrittenEntry>()
    for ((name, rawBytes) in entries) {
        val nameBytes = name.toByteArray(Charsets.UTF_8)
        val crc = CRC32().apply { update(rawBytes) }.value
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true)
        deflater.setInput(rawBytes)
        deflater.finish()
        val compBuf = ByteArray(maxOf(rawBytes.size + 64, 128))
        val compOut = ByteArrayOutputStream()
        while (!deflater.finished()) {
            val count = deflater.deflate(compBuf)
            if (count > 0) compOut.write(compBuf, 0, count)
        }
        deflater.end()
        val deflated = compOut.toByteArray()
        val useStored = deflated.size >= rawBytes.size
        val payload = if (useStored) rawBytes else deflated
        val method = if (useStored) ZipEntry.STORED else ZipEntry.DEFLATED

        val offset = archive.size().toLong()
        putU32(archive, 0x04034B50L)
        putU16(archive, 20)
        putU16(archive, 0) // clear streaming Data Descriptor flag 0x0008 for Toybox compatibility
        putU16(archive, method)
        putU16(archive, dosTime)
        putU16(archive, dosDate)
        putU32(archive, crc)
        putU32(archive, payload.size.toLong())
        putU32(archive, rawBytes.size.toLong())
        putU16(archive, nameBytes.size)
        putU16(archive, 0)
        archive.write(nameBytes)
        archive.write(payload)

        cdRecords.add(WrittenEntry(nameBytes, method, crc, payload.size.toLong(), rawBytes.size.toLong(), offset))
    }

    val cdOffset = archive.size().toLong()
    for (rec in cdRecords) {
        putU32(archive, 0x02014B50L)
        putU16(archive, 20)
        putU16(archive, 20)
        putU16(archive, 0)
        putU16(archive, rec.method)
        putU16(archive, dosTime)
        putU16(archive, dosDate)
        putU32(archive, rec.crc)
        putU32(archive, rec.compSize)
        putU32(archive, rec.uncompSize)
        putU16(archive, rec.nameBytes.size)
        putU16(archive, 0)
        putU16(archive, 0)
        putU16(archive, 0)
        putU16(archive, 0)
        putU32(archive, 0)
        putU32(archive, rec.localHeaderOffset)
        archive.write(rec.nameBytes)
    }
    val cdSize = archive.size().toLong() - cdOffset
    putU32(archive, 0x06054B50L)
    putU16(archive, 0)
    putU16(archive, 0)
    putU16(archive, cdRecords.size)
    putU16(archive, cdRecords.size)
    putU32(archive, cdSize)
    putU32(archive, cdOffset)
    putU16(archive, 0)

    val tmpFile = File(zipPath.parentFile, "${zipPath.name}.norm.tmp")
    FileOutputStream(tmpFile).use { it.write(archive.toByteArray()) }
    if (!tmpFile.renameTo(zipPath)) {
        tmpFile.copyTo(zipPath, overwrite = true)
        tmpFile.delete()
    }
}

val customKeystorePath = providers.environmentVariable("MIDEX_KEYSTORE").orNull?.takeIf { it.isNotBlank() }
    ?: providers.environmentVariable("EXTBRIDGE_KEYSTORE").orNull?.takeIf { it.isNotBlank() }
val customKeystore = customKeystorePath?.let { rootProject.file(it) }
if (customKeystore != null && !customKeystore.isFile) {
    throw GradleException("MIDEX_KEYSTORE points to non-existent file: ${customKeystore.absolutePath}")
}
val legacyKeystore = rootProject.file("exthelper.p12").takeIf { it.isFile }
val debugKeystore = rootProject.file(".extbridge-debug.keystore")
val releaseKeystore = customKeystore ?: legacyKeystore
val signingKeystore = releaseKeystore ?: debugKeystore

val envKeystorePass = providers.environmentVariable("MIDEX_KEYSTORE_PASS").orNull?.takeIf { it.isNotBlank() }
    ?: providers.environmentVariable("EXTBRIDGE_KEYSTORE_PASS").orNull?.takeIf { it.isNotBlank() }
val signingPassword = when {
    customKeystore != null -> envKeystorePass ?: "extbridge"
    legacyKeystore != null -> envKeystorePass ?: "extbridge"
    else -> "android"
}

val expectedCertOverride = (
    project.findProperty("expectedReleaseCertSha256")?.toString()?.takeIf { it.isNotBlank() }
        ?: providers.environmentVariable("MIDEX_EXPECTED_CERT_SHA256").orNull?.takeIf { it.isNotBlank() }
    )?.trim()?.lowercase()
val allowCustomReleaseCert =
    project.findProperty("allowCustomReleaseCert")?.toString()?.equals("true", ignoreCase = true) == true

val requireReleaseKey = (providers.environmentVariable("MIDEX_REQUIRE_RELEASE_KEY").orNull == "1")
    || (project.findProperty("requireReleaseKey")?.toString()?.equals("true", ignoreCase = true) == true)
    || (providers.environmentVariable("GITHUB_REF").orNull?.startsWith("refs/tags/v") == true)
val allowUnsignedRelease = !requireReleaseKey && (
    (providers.environmentVariable("MIDEX_ALLOW_UNSIGNED_RELEASE").orNull == "1")
        || (project.findProperty("allowUnsignedRelease")?.toString()?.equals("true", ignoreCase = true) == true)
    )
val isReleaseTaskRequested = gradle.startParameter.taskNames.any { it.contains("Release", ignoreCase = true) }

if ((requireReleaseKey || (isReleaseTaskRequested && !allowUnsignedRelease)) && releaseKeystore == null) {
    throw GradleException(
        "Release build requires MIDEX_KEYSTORE (or local exthelper.p12). " +
            "For keyless CI or local R8 verification, pass -PallowUnsignedRelease=true (or MIDEX_ALLOW_UNSIGNED_RELEASE=1)."
    )
}

var resolvedSigningAlias = "androiddebugkey"
var resolvedCertSha256 = expectedCertOverride ?: "0000000000000000000000000000000000000000000000000000000000000000"
var resolvedSigningSource = "placeholder"

if (signingKeystore.isFile) {
    val ks = KeyStore.getInstance(signingKeystore, signingPassword.toCharArray())
    resolvedSigningAlias = ks.aliases().toList().first { ks.isKeyEntry(it) }
    val cert = ks.getCertificate(resolvedSigningAlias)
        ?: throw GradleException("No certificate found for alias '$resolvedSigningAlias' in ${signingKeystore.name}")
    val actualSha256 = sha256Hex(cert.encoded)
    if (releaseKeystore != null && expectedCertOverride != null && !allowCustomReleaseCert
        && !actualSha256.equals(expectedCertOverride, ignoreCase = true)
    ) {
        throw GradleException(
            "Release keystore certificate SHA-256 mismatch! Expected $expectedCertOverride, got $actualSha256"
        )
    }
    resolvedCertSha256 = actualSha256
    resolvedSigningSource = when {
        customKeystore != null -> "MIDEX_KEYSTORE"
        legacyKeystore != null -> "exthelper.p12"
        else -> ".extbridge-debug.keystore"
    }
}

abstract class GenerateMidexBuildConfigTask : DefaultTask() {
    @get:Input
    abstract val expectedHelperCertSha256: Property<String>

    @get:Input
    abstract val helperPackage: Property<String>

    @get:Input
    abstract val binderDescriptor: Property<String>

    @get:Input
    abstract val signingSource: Property<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val pkgDir = outputDir.get().asFile.resolve("com/midex/daemon")
        pkgDir.mkdirs()
        val outFile = pkgDir.resolve("MidexBuildConfig.java")
        val content = """
            package com.midex.daemon;

            /**
             * Auto-generated by :helper:generateMidexBuildConfig (signing source: ${signingSource.get()}).
             * Do not edit manually.
             */
            public final class MidexBuildConfig {
                public static final String EXPECTED_HELPER_CERT_SHA256 = "${expectedHelperCertSha256.get()}";
                public static final String HELPER_PACKAGE = "${helperPackage.get()}";
                public static final String BINDER_DESC = "${binderDescriptor.get()}";

                private MidexBuildConfig() {}
            }
        """.trimIndent() + "\n"
        if (!outFile.exists() || outFile.readText(Charsets.UTF_8) != content) {
            outFile.writeText(content, Charsets.UTF_8)
        }
    }
}

val generateMidexBuildConfig = tasks.register<GenerateMidexBuildConfigTask>("generateMidexBuildConfig") {
    group = "build"
    description = "Generates MidexBuildConfig.java with the resolved helper signing certificate SHA-256."
    expectedHelperCertSha256.set(resolvedCertSha256)
    helperPackage.set("com.midex.app")
    binderDescriptor.set("com.midex.daemon.IMidexBridge")
    signingSource.set(resolvedSigningSource)
    outputDir.set(layout.buildDirectory.dir("generated/midexBuildConfig"))
}

android {
    namespace = "com.midex.app"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }
    buildToolsVersion = "36.1.0"
    defaultConfig {
        applicationId = "com.midex.app"
        minSdk = 33
        targetSdk = 36
        versionCode = 29
        versionName = "0.1.0"
        testInstrumentationRunner = "com.midex.tests.WindowRegression"
        ndk {
            abiFilters += "arm64-v8a"
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    androidResources {
        noCompress += "jar"
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
    lint {
        lintConfig = file("lint.xml")
    }
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
    sourceSets["main"].apply {
        manifest.srcFile("AndroidManifest.xml")
        java.directories.apply {
            clear()
            addAll(
                listOf(
                    "src",
                    "../bridge/src",
                    "../tools/xring-mode-unlock/lsposed/src",
                    "../tools/xring-mode-unlock/lsposed/shared",
                    "build/generated/midexBuildConfig",
                )
            )
        }
        kotlin.directories.apply { clear(); add("src") }
        res.directories.apply { clear(); add("res") }
        assets.directories.apply {
            clear()
            addAll(listOf("assets", "build/generated/daemonAssets", "build/generated/rootAssets"))
        }
        jniLibs.directories.apply { clear(); add("jniLibs") }
    }
    sourceSets["test"].apply {
        java.directories.apply { clear(); add("test") }
        kotlin.directories.apply { clear(); add("test") }
    }
    sourceSets["androidTest"].java.directories.apply { clear(); add("tests") }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    packaging {
        jniLibs.useLegacyPackaging = true
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
    signingConfigs {
        if (signingKeystore.isFile) {
            getByName("debug") {
                storeFile = signingKeystore
                storePassword = signingPassword
                keyAlias = resolvedSigningAlias
                keyPassword = signingPassword
            }
        }
        if (releaseKeystore != null) {
            create("release") {
                storeFile = releaseKeystore
                storePassword = signingPassword
                keyAlias = resolvedSigningAlias
                keyPassword = signingPassword
                enableV1Signing = false
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = if (releaseKeystore != null) {
                signingConfigs.getByName("release")
            } else {
                null
            }
        }
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.core:core:1.18.0")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("top.yukonga.miuix.kmp:miuix-ui-android:0.9.5-rc05")
    implementation("top.yukonga.miuix.kmp:miuix-preference-android:0.9.5-rc05")
    implementation("top.yukonga.miuix.kmp:miuix-blur-android:0.9.5-rc05")
    implementation("top.yukonga.miuix.kmp:miuix-glass-android:0.9.5-rc05")
    implementation("top.yukonga.miuix.kmp:miuix-squircle-android:0.9.5-rc05")
    implementation("dev.rikka.shizuku:aidl:13.1.5")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    compileOnly(files("../lsposed/libs/api-82.jar"))

    testImplementation("junit:junit:4.13.2")
}

// The shell/root bootstrap consumes a standalone dex jar as an APK asset.
val sdkDirectory = androidComponents.sdkComponents.sdkDirectory
val compileDaemon = tasks.register<JavaCompile>("compileDaemon") {
    dependsOn(generateMidexBuildConfig)
    source = fileTree("../bridge/src") { include("**/*.java") } +
        fileTree(generateMidexBuildConfig.flatMap { it.outputDir }) { include("**/*.java") }
    classpath = files(androidComponents.sdkComponents.bootClasspath)
    destinationDirectory.set(layout.buildDirectory.dir("daemon/classes"))
    sourceCompatibility = "11"
    targetCompatibility = "11"
    options.encoding = "UTF-8"
}
val daemonJar = tasks.register<Jar>("daemonJar") {
    dependsOn(compileDaemon)
    from(compileDaemon.flatMap { it.destinationDirectory })
    archiveFileName.set("daemon-classes.jar")
    destinationDirectory.set(layout.buildDirectory.dir("daemon"))
}
val dexDaemon = tasks.register<JavaExec>("dexDaemon") {
    dependsOn(daemonJar)
    val outputDir = layout.buildDirectory.dir("generated/daemonAssets")
    inputs.file(daemonJar.flatMap { it.archiveFile })
    outputs.file(outputDir.map { it.file("midex.jar") })
    classpath = files(sdkDirectory.map { it.file("build-tools/36.1.0/lib/d8.jar") })
    mainClass.set("com.android.tools.r8.D8")
    doFirst {
        outputDir.get().asFile.mkdirs()
        args = listOf(
            "--min-api", "30", "--lib",
            androidComponents.sdkComponents.bootClasspath.get().first().asFile.path,
            "--output", outputDir.get().file("midex.jar").asFile.path,
            daemonJar.get().archiveFile.get().asFile.path,
        )
    }
    doLast {
        val jarFile = outputDir.get().file("midex.jar").asFile
        if (!jarFile.isFile || jarFile.length() < 1024L) {
            throw GradleException("d8 completed without producing non-empty ${jarFile.absolutePath}")
        }
        normalizeZipArchive(jarFile)
    }
}
tasks.named("preBuild") { dependsOn(generateMidexBuildConfig, dexDaemon) }
tasks.matching { it.name.contains("Kotlin") || it.name.contains("JavaWithJavac") }.configureEach {
    dependsOn(generateMidexBuildConfig)
}

val bundleRootTools = tasks.register<Sync>("bundleRootTools") {
    into(layout.buildDirectory.dir("generated/rootAssets/root-tools"))
    from("assets-root-tools") { include("install.sh") }
    from("../tools/xring-mode-unlock") { include("external-refresh.sh") }
    from("../tools/xring-mode-unlock/prebuilt/violin") {
        include("drm-read-current", "live-mode-table", "extbridge_618_mode_cap.ko")
    }
    into("manual-v1") {
        from("../tools/xring-mode-unlock") { include("manual-refresh.sh", "trace-dp-policy.sh") }
        from("../tools/xring-mode-unlock/prebuilt/violin") {
            include("manual-timing", "manual-selector", "drm-read-props")
        }
    }
}
tasks.named("preBuild") { dependsOn(bundleRootTools) }

tasks.register<Zip>("bundleAutostartModule") {
    dependsOn(dexDaemon)
    from("assets/autostart")
    from(layout.buildDirectory.file("generated/daemonAssets/midex.jar"))
    archiveFileName.set("Midex-Autostart-0.1.0.zip")
    destinationDirectory.set(layout.buildDirectory.dir("outputs/module"))
}

tasks.register<Copy>("exportDebug") {
    dependsOn("assembleDebug")
    from(layout.buildDirectory.file("outputs/apk/debug/helper-debug.apk")) { rename { "midex.apk" } }
    from(layout.buildDirectory.file("generated/daemonAssets/midex.jar"))
    into(rootProject.layout.buildDirectory.dir("out"))
}

tasks.register<Copy>("exportRelease") {
    dependsOn("assembleRelease")
    from(layout.buildDirectory.dir("outputs/apk/release")) {
        include("*-release.apk", "*-release-unsigned.apk")
        rename { name -> if (name.contains("unsigned")) "midex-release-unsigned.apk" else "midex-release.apk" }
    }
    from(layout.buildDirectory.file("generated/daemonAssets/midex.jar"))
    into(rootProject.layout.buildDirectory.dir("out"))
}
