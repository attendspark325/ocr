import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

// Release signing is read from keystore.properties (git-ignored) or environment variables.
// No credentials are hardcoded in source.
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun signingValue(key: String, env: String): String? =
    keystoreProps.getProperty(key) ?: System.getenv(env)
val firebaseAppId = providers.gradleProperty("firebaseAppId")
    .orElse("1:152081478754:web:e0bdec48f90dfc331dcd3b")
    .get()

android {
    // Per-ABI APKs (smaller downloads) plus one universal APK. The AAB is split by Play automatically.
    splits {
        abi {
            // AGP cannot shrink resources for split APKs and a bundle in one build, so splits are off for bundle tasks.
            isEnable = gradle.startParameter.taskNames.none { it.contains("bundle", ignoreCase = true) }
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }
    namespace = "ai.scriptum.ocr"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "ai.scriptum.ocr"
        minSdk = 26
        // Ship only the ABIs we support (x86 32-bit is dropped; it is emulator-only in practice).
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables { useSupportLibrary = true }
        buildConfigField("String", "FIREBASE_API_KEY", "\"AIzaSyArCwM-CwzqYpA5pJ6aHbfI3UuE3M3Dy0\"")
        buildConfigField("String", "FIREBASE_DATABASE_URL", "\"https://studio-1281159728-79a8e-default-rtdb.asia-southeast1.firebasedatabase.app\"")
        buildConfigField("String", "FIREBASE_PROJECT_ID", "\"studio-1281159728-79a8e\"")
        buildConfigField("String", "FIREBASE_STORAGE_BUCKET", "\"studio-1281159728-79a8e.firebasestorage.app\"")
        buildConfigField("String", "FIREBASE_SENDER_ID", "\"152081478754\"")
        buildConfigField("String", "FIREBASE_APP_ID", "\"$firebaseAppId\"")
    }

    signingConfigs {
        create("release") {
            val storePath = signingValue("storeFile", "SCRIPTUM_KEYSTORE_FILE")
            if (storePath != null) {
                storeFile = rootProject.file(storePath)
                storePassword = signingValue("storePassword", "SCRIPTUM_KEYSTORE_PASSWORD")
                keyAlias = signingValue("keyAlias", "SCRIPTUM_KEY_ALIAS")
                keyPassword = signingValue("keyPassword", "SCRIPTUM_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            isDebuggable = true
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            val release = signingConfigs.getByName("release")
            if (release.storeFile != null) signingConfig = release
        }
    }

    // Build variants: "dev" points at a local/LAN backend, "prod" at the production API.
    // The base URL can always be changed at runtime in Settings > Server.
    flavorDimensions += "env"
    productFlavors {
        create("dev") {
            dimension = "env"
            applicationIdSuffix = ".dev"
            buildConfigField("String", "DEFAULT_API_BASE_URL", "\"http://10.0.2.2:3000/\"")
            resValue("string", "app_name", "Scriptum AI Dev")
        }
        create("prod") {
            dimension = "env"
            buildConfigField("String", "DEFAULT_API_BASE_URL", "\"https://api.scriptum.example/\"")
            resValue("string", "app_name", "Scriptum AI")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
        resValues = true
    }
    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/LICENSE*", "/META-INF/NOTICE*")
        jniLibs.useLegacyPackaging = false
    }
    lint {
        abortOnError = true
        checkReleaseBuilds = true
        disable += setOf("MissingTranslation")
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        freeCompilerArgs.addAll("-opt-in=androidx.compose.material3.ExperimentalMaterial3Api", "-Xannotation-default-target=param-property")
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.generateKotlin", "true")
}

dependencies {
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.firebase.database)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.splashscreen)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.navigation.compose)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material3.window)
    implementation(libs.compose.icons.extended)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.sqlcipher)
    implementation(libs.androidx.sqlite)

    implementation(libs.work.runtime)
    implementation(libs.camera.core)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.view)
    implementation(libs.datastore.preferences)
    implementation(libs.exifinterface)

    implementation(libs.retrofit)
    implementation(libs.retrofit.serialization)
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)
    implementation(libs.okhttp.sse)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play)
    implementation(libs.coil.compose)
    implementation(libs.coil.okhttp)

    implementation(libs.mlkit.text.latin)
    implementation(libs.mlkit.text.devanagari)
    implementation(libs.mlkit.language.id)
    implementation(libs.opencv)

    testImplementation(libs.junit)
}
