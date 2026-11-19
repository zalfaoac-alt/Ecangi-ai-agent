plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.kapt")
    id("org.jetbrains.kotlin.plugin.compose")
    jacoco
}
android {
    namespace = "org.ecangi.agent"
    compileSdk = 36
    defaultConfig {
        applicationId = "org.ignacio.aiagent"
        minSdk = 26
        targetSdk = 35
        ndk { abiFilters += "arm64-v8a" }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = 46
        versionName = "7.1.0"
        buildConfigField("boolean", "FEATURE_AUTONOMY_L0", "true")
        buildConfigField("boolean", "FEATURE_AUTONOMY_L1", "true")
        buildConfigField("boolean", "FEATURE_AUTONOMY_L2", "true")
        buildConfigField("boolean", "FEATURE_AUTONOMY_L3", "false")
        buildConfigField("boolean", "FEATURE_AUTONOMY_L4", "false")
        // API keys are user-managed and must never be compiled into an APK.
        buildConfigField("String", "GROQ_API_KEY", "\"\"")
    }
    signingConfigs {
        create("stable") {
            val path = System.getenv("IGNACIO_KEYSTORE_PATH")
            if (!path.isNullOrBlank()) {
                storeFile = file(path)
                storePassword = System.getenv("IGNACIO_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("IGNACIO_KEY_ALIAS")
                keyPassword = System.getenv("IGNACIO_KEY_PASSWORD")
            }
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (!System.getenv("IGNACIO_KEYSTORE_PATH").isNullOrBlank()) {
                signingConfig = signingConfigs.getByName("stable")
            }
        }
        getByName("debug") {
            if (!System.getenv("IGNACIO_KEYSTORE_PATH").isNullOrBlank()) {
                signingConfig = signingConfigs.getByName("stable")
            }
        }
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.testLogging {
                events("passed", "failed", "skipped")
                exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
                showExceptions = true
                showCauses = true
                showStackTraces = true
            }
        }
    }
    buildTypes.getByName("debug").isTestCoverageEnabled = true
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    // Android Google Identity Services authorization client (OAuth2, owner consent).
    implementation("com.google.android.gms:play-services-auth:22.0.0")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.compose.material3:material3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // Bundled Latin OCR model: works fully offline after installation.
    implementation("com.google.mlkit:text-recognition:16.0.1")
    // llama.cpp and ggml native ARM64 libraries are inside the AAR/APK.
    // Compatible GGUF model weights are user-imported into private storage.
    implementation("dev.ffmpegkit-maintained:llama-android:0.1.1")
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    implementation("com.squareup.retrofit2:retrofit:2.11.0")
    implementation("com.google.code.gson:gson:2.11.0")
    implementation("com.squareup.retrofit2:converter-scalars:2.11.0")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    implementation("net.zetetic:sqlcipher-android:4.20.0")
    implementation("androidx.sqlite:sqlite:2.7.0")
    kapt("androidx.room:room-compiler:2.8.5")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    testImplementation("junit:junit:4.13.2")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("org.robolectric:robolectric:4.13")
    testImplementation("org.robolectric:android-all-instrumented:9-robolectric-4913185-2-i7")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("org.json:json:20240303")
    testImplementation("io.mockk:mockk:1.13.13")
    testImplementation("io.mockk:mockk-android:1.13.13")
}


// JaCoCo JVM unit coverage: report is evidence, not a certification threshold.
tasks.register<org.gradle.testing.jacoco.tasks.JacocoReport>("unitTestCoverageReport") {
    dependsOn("testDebugUnitTest")
    // AGP 8.x stores JVM unit-test coverage under outputs/unit_test_code_coverage.
    // Keep the legacy Gradle JaCoCo location for compatibility.
    executionData.setFrom(fileTree(layout.buildDirectory) {
        include("outputs/unit_test_code_coverage/debugUnitTest/*.exec")
        include("jacoco/testDebugUnitTest.exec")
    })
    classDirectories.setFrom(fileTree(layout.buildDirectory.dir("tmp/kotlin-classes/debug")) {
        exclude(
            "**/ui/**",
            "**/*Activity*",
            "**/*Screen*",
            "**/*Compose*",
            "**/R.class",
            "**/R$*.class",
            "**/BuildConfig.*",
            "**/*_Factory.*",
            "**/*_Impl.*"
        )
    })
    sourceDirectories.setFrom(files("src/main/java"))
    reports {
        xml.required.set(true)
        xml.outputLocation.set(layout.buildDirectory.file("reports/jacoco/unitTestCoverageReport/report.xml"))
        html.required.set(true)
        html.outputLocation.set(layout.buildDirectory.dir("reports/jacoco/unitTestCoverageReport/html"))
    }
}
