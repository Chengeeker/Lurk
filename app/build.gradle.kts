plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.lurk"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "com.lurk"
        minSdk = 24
        targetSdk = 36
        versionCode = 140
        // Resume normal patch versions after the approved Compose release.
        versionName = "3.2.14"
        ndk { abiFilters += "arm64-v8a" }
    }
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; buildConfig = true }
    sourceSets.getByName("main").assets.srcDir("../third_party")
    testOptions { unitTests.isIncludeAndroidResources = true }
    val lurkBksFile = System.getenv("LURK_BKS_FILE")?.let(::file)
    val lurkBksStorePassword = System.getenv("LURK_BKS_STORE_PASSWORD")
    val lurkBksStoreType = System.getenv("LURK_BKS_STORE_TYPE") ?: "BKS"
    val lurkBksKeyAlias = System.getenv("LURK_BKS_KEY_ALIAS")
    val lurkBksKeyPassword = System.getenv("LURK_BKS_KEY_PASSWORD")
    val useLurkBks = lurkBksFile != null && lurkBksStorePassword != null && lurkBksKeyAlias != null && lurkBksKeyPassword != null
    if (useLurkBks) signingConfigs.create("lurkBks") {
        storeFile = lurkBksFile
        storeType = lurkBksStoreType
        storePassword = lurkBksStorePassword
        keyAlias = lurkBksKeyAlias
        keyPassword = lurkBksKeyPassword
    }
    buildTypes {
        release {
            if (providers.gradleProperty("ciUnsignedRelease").orNull != "true") {
                signingConfig = signingConfigs.getByName(if (useLurkBks) "lurkBks" else "debug")
            }
            isMinifyEnabled = false
        }
    }
}

dependencies {
    implementation("io.github.kyant0:backdrop:1.0.6")
    implementation("com.github.QWEA0:liquidglass:v2.0.11")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.window:window:1.4.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.compose.foundation:foundation")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("io.coil-kt:coil-gif:2.7.0")
    implementation("androidx.exifinterface:exifinterface:1.4.2")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.media3:media3-exoplayer:1.9.2")
    implementation("androidx.media3:media3-exoplayer-hls:1.9.2")
    implementation("androidx.media3:media3-ui:1.9.2")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.robolectric:robolectric:4.16.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

// A transitive runtime upgrade must not leave app bytecode compiled against an older Compose API.
val verifyComposeAlignment by tasks.registering {
    doLast {
        val report = mutableListOf<String>()
        val mismatches = mutableListOf<String>()
        for (variant in listOf("debug", "release")) {
            fun versions(suffix: String) = configurations.getByName(variant + suffix)
                .incoming.resolutionResult.allComponents.mapNotNull { it.moduleVersion }
                .filter { it.group.startsWith("androidx.compose.") }
                .associate { "${it.group}:${it.name}" to it.version }
            val compile = versions("CompileClasspath")
            val runtime = versions("RuntimeClasspath")
            for ((module, version) in compile.toSortedMap()) {
                val packaged = runtime[module]
                val line = "$variant $module compile=$version runtime=$packaged"
                report += line
                if (version != packaged) mismatches += line
            }
        }
        val output = layout.buildDirectory.file("reports/compose-alignment.txt").get().asFile
        output.parentFile.mkdirs()
        output.writeText(report.joinToString("\n"))
        check(mismatches.isEmpty()) { "Compose compile/runtime mismatch:\n" + mismatches.joinToString("\n") }
        logger.lifecycle("Compose compile/runtime alignment verified for debug and release")
    }
}
tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(verifyComposeAlignment) }

