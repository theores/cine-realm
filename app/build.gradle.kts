import java.util.zip.ZipFile

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Resolve the same SDK jars used by Robolectric 4.14.1 before starting the test JVM.
// Both CI and release use Gradle's dependency cache and retries instead of fetching
// Maven artifacts in the middle of a test. Keep this list in sync with @Config SDKs.
// Keep each API in its own configuration so version conflict resolution cannot
// discard the older platform jars in favour of API 35.
val ciAndroidJars = listOf("5.0.2_r3-robolectric-r0-i7", "9-robolectric-4913185-2-i7",
    "13-robolectric-9030017-i7", "15-robolectric-12650502-i7").map { sdk ->
    configurations.detachedConfiguration(
        dependencies.create("org.robolectric:android-all-instrumented:$sdk@jar")
    ).apply { isTransitive = false }
}
val robolectricDir = layout.buildDirectory.dir("robolectric-sdks")
val prepareTestSdks by tasks.registering(Sync::class) {
    from(ciAndroidJars)
    into(robolectricDir)
}

val packagedAssets = layout.buildDirectory.dir("generated/packagedAssets")
val preparePackagedAssets by tasks.registering(Sync::class) {
    from("src/main/assets")
    into(packagedAssets)
    exclude("licenses/ffmpeg-6.0.1-source.tar.xz", "licenses/media3-ffmpeg-1.6.1-source.zip",
        "licenses/build-native.sh", "licenses/build.ps1")
}

val releaseVersion = providers.environmentVariable("CR_VERSION").orElse("1.0.0").get()
val parts = releaseVersion.split(".").map { it.toInt() }
require(parts.size == 3 && parts[0] in 0..2099 && parts.drop(1).all { it in 0..999 })
fun setting(name: String, fallback: String = "") = providers.environmentVariable("CR_" + name).orElse(fallback).get()
val signingPath = setting("STORE")

android {
    namespace = "com.watchtv"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.cinerealm.app"
        minSdk = 21
        targetSdk = 35
        ndk.abiFilters.addAll(listOf("armeabi-v7a", "arm64-v8a"))
        versionCode = (parts[0] * 1000000 + parts[1] * 1000 + parts[2])
        versionName = releaseVersion
        resValue("string", "app_name", "映界")
        buildConfigField("String", "NAME", "\"映界\"")
        buildConfigField("String", "REPO", "\"theores/cine-realm\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures { compose = true; buildConfig = true }
    if (signingPath.isNotEmpty()) signingConfigs.create("production") {
        storeFile = file(signingPath)
        storePassword = setting("PASSWORD")
        keyAlias = "cinerealm"
        keyPassword = setting("PASSWORD")
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            if (signingPath.isNotEmpty()) signingConfig = signingConfigs.getByName("production")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.systemProperty("roborazzi.test.record", providers.gradleProperty("recordDesign").orElse("false").get())
            if (providers.environmentVariable("GITHUB_ACTIONS").orNull == "true") {
                it.dependsOn(prepareTestSdks)
                it.systemProperty("robolectric.dependency.dir", robolectricDir.get().asFile.absolutePath)
            }
            it.systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
            if (!providers.gradleProperty("recordDesign").orElse("false").get().toBoolean()) it.exclude("**/DesignSnapshotTest*")
            it.jvmArgs("--add-opens=java.base/java.lang=ALL-UNNAMED", "--add-opens=java.base/java.util=ALL-UNNAMED")
        }
    }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    sourceSets.getByName("main").assets.setSrcDirs(listOf(packagedAssets))
}

val audioDecoderSources by tasks.registering(Zip::class) {
    archiveFileName.set("cine-realm-${android.defaultConfig.versionName}-audio-decoder-source.zip")
    destinationDirectory.set(layout.buildDirectory.dir("outputs/source"))
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
    from("src/main/assets/licenses") {
        include("*.txt", "*-source.tar.xz", "*-source.zip")
        into("sources")
    }
    from(rootProject.file("tools/audio-decoder")) {
        include("build.ps1", "build-native.sh", "build-avc.sh", "watchtv_avc.c", "sources.json")
        into("tools/audio-decoder")
    }
    from("src/main/java/com/watchtv/ui/SoftwareAvcRenderer.java") { into("tools/audio-decoder") }
    from(rootProject.file("README.md"))
    doFirst {
        listOf("ffmpeg-6.0.1-source.tar.xz", "media3-ffmpeg-1.6.1-source.zip").forEach { source ->
            check(file("src/main/assets/licenses/$source").isFile) { "缺少对应源码：$source，请先重建音频扩展" }
        }
    }
}

tasks.named("preBuild") {
    dependsOn(preparePackagedAssets, audioDecoderSources)
    doFirst {
        val decoder = file("libs/media3-decoder-ffmpeg-1.6.1.aar")
        check(decoder.isFile) { "缺少音频解码扩展，请运行 tools\\audio-decoder\\build.ps1" }
        ZipFile(decoder).use { archive ->
            val manifest = archive.getEntry("AndroidManifest.xml") ?: error("音频扩展缺少清单")
            val factory = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            val document = archive.getInputStream(manifest).use { factory.newDocumentBuilder().parse(it) }
            val sdk = document.getElementsByTagName("uses-sdk").item(0) as? org.w3c.dom.Element
            val minimum = sdk?.getAttributeNS("http://schemas.android.com/apk/res/android", "minSdkVersion")?.toIntOrNull()
            check(minimum != null && minimum <= android.defaultConfig.minSdk!!) { "音频扩展最低系统不兼容，请重新编译 API 21 原生库" }
            android.defaultConfig.ndk.abiFilters.forEach { abi ->
                check(archive.getEntry("jni/$abi/libffmpegJNI.so") != null) { "音频解码扩展缺少架构：$abi" }
            }
        }
    }
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    implementation(platform("androidx.compose:compose-bom:2025.04.01"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.commonmark:commonmark:0.24.0")
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0") { exclude(group = "com.google.zxing", module = "core") }
    implementation("com.google.zxing:core:3.3.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("androidx.media3:media3-exoplayer:1.6.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.6.1")
    implementation("androidx.media3:media3-exoplayer-dash:1.6.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.6.1")
    implementation("androidx.media3:media3-ui:1.6.1")
    implementation("androidx.concurrent:concurrent-futures:1.2.0")
    implementation("androidx.media3:media3-effect:1.6.1")
    implementation(files("libs/media3-decoder-ffmpeg-1.6.1.aar"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("com.squareup.okhttp3:okhttp-tls:4.12.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.44.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.44.0")
    androidTestImplementation(platform("androidx.compose:compose-bom:2025.04.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
