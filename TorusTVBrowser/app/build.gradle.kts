// SPDX-License-Identifier: GPL-3.0-only
// Torus TV Browser – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
import java.util.Properties
import java.security.KeyStore
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val signingFile = providers.gradleProperty("torusSigningFile")
    .map { rootProject.file(it) }
    .orElse(rootProject.layout.projectDirectory.file("../torustvbrowser-keystore-passwords.txt").asFile)
val credentials = Properties().apply {
    val source = signingFile.get()
    if (source.isFile) source.inputStream().use(::load)
}

android {
    namespace = "uk.jj.torustvbrowser"
    compileSdk = 35
    buildToolsVersion = "35.0.0"
    defaultConfig {
        applicationId = "uk.jj.torustvbrowser"
        minSdk = 29
        targetSdk = 35
        versionCode = 12
        versionName = "1.0.11"
    }
    signingConfigs {
        create("protectedRelease") {
            if (credentials.containsKey("storeFile")) {
                storeFile = signingFile.get().parentFile.resolve(credentials.getProperty("storeFile"))
                storePassword = credentials.getProperty("storePassword")
                keyAlias = credentials.getProperty("keyAlias")
                keyPassword = credentials.getProperty("keyPassword")
                storeType = "JKS"
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            if (credentials.containsKey("storeFile")) signingConfig = signingConfigs.getByName("protectedRelease")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
    kotlinOptions { jvmTarget = "17" }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { buildConfig = true }
}

val releaseCertificate = "3731b7f6d4a817208109db42ffbf9c437d96412f68c8f84afe32195d7d0eac11"
val verifyReleaseKey by tasks.registering {
    group = "verification"
    doLast {
        require(android.defaultConfig.applicationId == "uk.jj.torustvbrowser")
        require((android.defaultConfig.versionCode ?: 0) >= 6)
        // Without the private key files this builds an unsigned APK, for checking a release against the source.
        if (!credentials.containsKey("storeFile")) return@doLast
        val privateStore = signingFile.get().parentFile.resolve(credentials.getProperty("storeFile"))
        require(privateStore.isFile) { "The original release keystore is required." }
        val key = KeyStore.getInstance("JKS")
        privateStore.inputStream().use { key.load(it, credentials.getProperty("storePassword").toCharArray()) }
        val cert = requireNotNull(key.getCertificate(credentials.getProperty("keyAlias"))) { "Release alias not found." }
        val actual = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        require(actual == releaseCertificate) { "The release keystore certificate has changed." }
    }
}
tasks.matching { it.name == "validateSigningRelease" || it.name == "assembleRelease" }
    .configureEach { dependsOn(verifyReleaseKey) }

dependencies {
    implementation("androidx.webkit:webkit:1.13.0")
    implementation("com.google.zxing:core:3.5.3")
    testImplementation("junit:junit:4.13.2")
    testImplementation("com.ibm.icu:icu4j:76.1")
}
