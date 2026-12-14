import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("rust")
}

val tauriProperties = Properties().apply {
    val propFile = file("tauri.properties")
    if (propFile.exists()) {
        propFile.inputStream().use { load(it) }
    }
}

val hasFirebaseConfig = file("google-services.json").isFile
if (hasFirebaseConfig) apply(plugin = "com.google.gms.google-services")

val releaseSigning = listOf(
    "OMNIX_ANDROID_KEYSTORE", "OMNIX_ANDROID_STORE_PASSWORD",
    "OMNIX_ANDROID_KEY_ALIAS", "OMNIX_ANDROID_KEY_PASSWORD",
).map { providers.environmentVariable(it).orNull }
require(releaseSigning.none { it != null } || releaseSigning.all { !it.isNullOrBlank() }) {
    "Provide all four OMNIX_ANDROID signing variables for a signed release."
}

android {
    providers.environmentVariable("OMUX_NETWORK_LIBS").orNull?.let { libs ->
        sourceSets.getByName("main").jniLibs.srcDir(libs)
        packaging.jniLibs.useLegacyPackaging = true
        packaging.jniLibs.keepDebugSymbols.add("*/libomuxnet.so")
    }
    compileSdk = 37
    namespace = "in.co.omnix.workspace"
    defaultConfig {
        manifestPlaceholders["usesCleartextTraffic"] = "false"
        applicationId = "in.co.omnix.workspace"
        if (!hasFirebaseConfig) {
            mapOf("app_id" to "google_app_id", "project_id" to "project_id",
                  "sender_id" to "gcm_defaultSenderId", "api_key" to "google_api_key").forEach { (field, resource) ->
                val key = "omux.firebase." + field
                val value = providers.gradleProperty(key).orElse("").get()
                require(value.matches(Regex("[a-zA-Z0-9:_-]*"))) { "Invalid value for " + key }
                resValue("string", resource, value)
            }
        }
        minSdk = 26
        targetSdk = 37
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = providers.environmentVariable("OMNIX_ANDROID_VERSION_CODE")
            .orElse("2000").get().toInt()
        versionName = tauriProperties.getProperty("tauri.android.versionName", "0.2.0")
    }
    signingConfigs {
        if (releaseSigning.all { it != null }) create("distribution") {
            storeFile = file(releaseSigning[0]!!)
            storePassword = releaseSigning[1]
            keyAlias = releaseSigning[2]
            keyPassword = releaseSigning[3]
        }
    }
    buildTypes {
        getByName("debug") {
            applicationIdSuffix = ".debug"
            isDebuggable = true
            isJniDebuggable = true
            isMinifyEnabled = false
            packaging {
                jniLibs.keepDebugSymbols.add("*/arm64-v8a/*.so")
                jniLibs.keepDebugSymbols.add("*/armeabi-v7a/*.so")
                jniLibs.keepDebugSymbols.add("*/x86/*.so")
                jniLibs.keepDebugSymbols.add("*/x86_64/*.so")
            }
        }
        getByName("release") {
            signingConfig = signingConfigs.findByName("distribution")
            optimization {
               enable = true
            }
            proguardFiles(
                *fileTree(".") {
                  include("**/*.pro")
                  exclude("build/**")
                }.files.toTypedArray()
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging {
        resources.excludes += setOf("META-INF/versions/**", "META-INF/INDEX.LIST", "META-INF/LICENSE.md")
    }
    buildFeatures {
        buildConfig = true
        resValues = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

rust {
    rootDirRel = "../../../"
}

dependencies {
    implementation("com.google.firebase:firebase-messaging:25.0.1")
    implementation("androidx.webkit:webkit:1.14.0")
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.browser:browser:1.9.0")
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("org.bouncycastle:bctls-jdk18on:1.87")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.lifecycle:lifecycle-process:2.10.0")
    implementation("androidx.work:work-runtime:2.12.0")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.1.4")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.5.0")
}

apply(from = file("tauri.build.gradle.kts"))
