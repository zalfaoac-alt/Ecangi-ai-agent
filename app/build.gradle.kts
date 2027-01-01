import java.util.Properties

plugins {
    id("io.gitlab.arturbosch.detekt")
    id("org.jetbrains.kotlinx.kover")
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
// Opt-in internal trial. A different application ID keeps the owner's existing install and data intact.
val eagleTrial = providers.gradleProperty("eagleTrial").map { it == "true" }.orElse(false).get()

android {
    namespace = "org.ecangi.agent"
    compileSdk = 35
    defaultConfig {
        applicationId = if (eagleTrial) "org.ignacio.aiagent.trial" else "org.ignacio.aiagent"
        manifestPlaceholders["eagleDisplayName"] = if (eagleTrial) "Eagle Trial" else "Eagle"
        minSdk = 30 // Owner-approved minimum Android 11; Android 14/15 remain the priority gates.
        targetSdk = 34
        versionCode = 10000
        val trialBuildId = System.getenv("GITHUB_SHA")
            ?.takeIf { it.matches(Regex("[0-9a-f]{40}")) }?.take(8) ?: "local"
        versionName = if (eagleTrial) "minimal-recovery-1-trial-$trialBuildId" else "minimal-recovery-1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Phase 5A (owner-approved 2026-11-28): every incident names the exact build it happened on.
        buildConfigField("String", "GIT_SHA", "\"${(System.getenv("GITHUB_SHA") ?: "local").take(12)}\"")
        val auditCommit = System.getenv("GITHUB_SHA")?.takeIf { it.matches(Regex("[0-9a-f]{40}")) } ?: "local"
        buildConfigField("String", "AUDIT_COMMIT", "\"$auditCommit\"")
        // The reference version this build descends from, e.g. EAGLE-BASE-1+1 (see app/eagle-base.properties).
        val eagleBaseFile = Properties().apply { file("eagle-base.properties").inputStream().use { load(it) } }
        buildConfigField("String", "EAGLE_BASE", "\"${eagleBaseFile.getProperty("base")}+${eagleBaseFile.getProperty("plus")}\"")
        buildConfigField("int", "BUILD_NUMBER", System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()?.toString() ?: "0")
    }
    // One fixed debug key for every CI build, so each new APK installs over the old one and keeps keys and memory.
    signingConfigs {
        getByName("debug") {
            storeFile = file("eagle-debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    // Local-only approved artwork, never read by public CI and never bundled into the standard app.
    providers.gradleProperty("eaglePrivateArtDir").orNull?.let { privateArt ->
        require(eagleTrial) { "Private artwork can only be bundled in Eagle Trial" }
        sourceSets.getByName("main").assets.srcDir(privateArt)
    }
    // Opt-in hosted exam; the normal JVM gate does not compile or skip it.
    if (System.getenv("EAGLE_APPS_LIVE") == "1") sourceSets.getByName("test").java.srcDir("src/appsLive/java")
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    // The mail libraries each carry the same notice and provider-list files; Eagle names its mail classes itself.
    packaging { resources { pickFirsts += setOf("META-INF/LICENSE.md", "META-INF/NOTICE.md", "META-INF/javamail.providers") } }
    // Search by meaning runs on 64-bit phones (and the 64-bit test device); elsewhere the search by words stays alone.
    packaging { jniLibs { excludes += setOf("lib/armeabi-v7a/libonnxruntime*.so", "lib/x86/libonnxruntime*.so") } }
}
dependencies {
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.fragment:fragment:1.8.5") // Firebase App Check pulls an older Fragment that lint rejects for activity-result APIs
    implementation("androidx.exifinterface:exifinterface:1.4.2")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation(platform("com.google.firebase:firebase-bom:35.2.0"))
    implementation("com.google.firebase:firebase-ai")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    debugImplementation("com.google.firebase:firebase-appcheck-debug")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    implementation("org.jsoup:jsoup:1.24.1")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0") // runs the small memory model on the phone (MIT)
    // Only the trial of the real memory model on a desktop (meaning-model workflow) needs the desktop library.
    if (System.getenv("EAGLE_MEANING_DIR") != null) testRuntimeOnly("com.microsoft.onnxruntime:onnxruntime:1.32.0")
    // Provider independence: Gmail reached directly over IMAP/SMTP (JavaMail for Android and its Gmail extension).
    implementation("com.sun.mail:android-mail:1.6.8")
    implementation("com.sun.mail:gimap:1.6.8") { isTransitive = false } // its classes need only android-mail
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    // PDFBox still asks for Bouncy Castle 1.72, which has known faults in reading hostile files; the corrected one instead.
    constraints {
        for (part in listOf("bcprov", "bcpkix", "bcutil")) implementation("org.bouncycastle:$part-jdk15to18:1.87")
    }
    // Phase 4 (memory): encrypted SQLite with FTS5 for the archive index; the same pairing mainstream encrypted apps use.
    implementation("net.zetetic:sqlcipher-android:4.9.0@aar")
    implementation("androidx.sqlite:sqlite:2.4.0")
    // Repeating reminders: the calendar standard RFC 5545 (Apache 2.0; its two small companions are by the same author).
    implementation("org.dmfs:lib-recur:0.17.1")
    // Owner-approved 2026-11-27 (VOICE-02): WebRTC voice activity detection, on the phone (MIT, < 1 MB).
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    // Instrumentation-only dependencies; the production dependency graph is unchanged.
    androidTestImplementation(platform("androidx.compose:compose-bom:2024.12.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test:rules:1.7.0")
    androidTestImplementation("androidx.test:core-ktx:1.7.0")
    androidTestImplementation("androidx.work:work-testing:2.12.0")
}

tasks.withType<Test>().configureEach {
    reports {
        junitXml.required.set(true)
        html.required.set(true)
    }
}

// Findings are enforced by the per-rule ratchet, not by detekt's global issue cap.
detekt {
    ignoreFailures = true
    basePath = rootDir.path
}
