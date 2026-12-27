plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

// Share the shipping engine, database, sync and updater without importing either legacy UI.
val original = rootProject.layout.projectDirectory.dir("../app/src")
val readerPackage = "top/steeefanie/leafreader"
val syncReaderSources by tasks.registering(Sync::class) {
    from(original.dir("main/java")) {
        include(
            "$readerPackage/drive/BookDeletion.kt",
            "$readerPackage/drive/BookDownloader.kt",
            "$readerPackage/drive/BookDownloadQueue.kt",
            "$readerPackage/drive/DriveClient.kt",
            "$readerPackage/drive/DriveDatabase.kt",
            "$readerPackage/drive/DriveService.kt",
            "$readerPackage/drive/FullSyncQueue.kt",
            "$readerPackage/drive/PreferenceWrites.kt",
            "$readerPackage/drive/ProgressSync.kt",
            "$readerPackage/drive/SecureCredentials.kt",
            "$readerPackage/drive/StateMerge.kt",
            "$readerPackage/reader/EinkPdfEngineProvider.kt",
            "$readerPackage/reader/epub/EpubChapterParser.kt",
            "$readerPackage/reader/epub/EpubTypesetter.kt",
            "$readerPackage/reader/epub/NativeEpubView.kt",
            "$readerPackage/reader/fonts/FontIndex.kt",
            "$readerPackage/reader/fonts/FontPreview.kt",
            "$readerPackage/reader/fonts/OpenTypeFont.kt",
            "$readerPackage/reader/fonts/SystemFontCatalog.kt",
            "$readerPackage/reader/ReaderState.kt",
            "$readerPackage/reader/ReadingEngine.kt",
            "$readerPackage/reader/TextBookmarks.kt",
            "$readerPackage/storage/Database.kt",
            "$readerPackage/storage/ProgressExchange.kt",
            "$readerPackage/storage/ReadingTheme.kt",
            "$readerPackage/storage/Repository.kt",
            "$readerPackage/storage/Settings.kt",
            "$readerPackage/storage/TypographyOptions.kt",
            "$readerPackage/ui/AppearanceEditor.kt",
            "$readerPackage/ui/AppUpdate.kt",
        )
    }
    into(layout.buildDirectory.dir("shared/main"))
}
val syncReaderTests by tasks.registering(Sync::class) {
    from(original.dir("test/java")) {
        include(
            "$readerPackage/drive/BookDownloadQueueTest.kt",
            "$readerPackage/drive/DownloadBodyTest.kt",
            "$readerPackage/drive/DriveClientTest.kt",
            "$readerPackage/drive/PreferenceWritesTest.kt",
            "$readerPackage/drive/StateMergeTest.kt",
            "$readerPackage/drive/StateSizeTest.kt",
            "$readerPackage/reader/epub/EpubChapterParserTest.kt",
            "$readerPackage/reader/fonts/FontIndexTest.kt",
            "$readerPackage/reader/fonts/OpenTypeFontTest.kt",
            "$readerPackage/reader/PdfReadingOffsetTest.kt",
            "$readerPackage/reader/PdfTurnEdgeTest.kt",
            "$readerPackage/reader/TextBookmarksTest.kt",
            "$readerPackage/storage/ProgressExchangeTest.kt",
            "$readerPackage/storage/ReadingThemeTest.kt",
            "$readerPackage/storage/TypographyOptionsTest.kt",
            "$readerPackage/ui/AppearanceEditorTest.kt",
            "$readerPackage/ui/AppUpdateTest.kt",
        )
    }
    into(layout.buildDirectory.dir("shared/test"))
}

tasks.named("preBuild") { dependsOn(syncReaderSources, syncReaderTests) }

// FontIndexTest reads the same source asset that is packaged in both applications.
tasks.withType<Test>().configureEach { workingDir(rootProject.file("../app")) }

android {
    namespace = "top.steeefanie.leafreader"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    buildToolsVersion = "37.0.0"
    defaultConfig {
        applicationId = "top.steeefanie.leafreader.phone"
        minSdk = 31
        targetSdk = 35
        versionCode = 19
        versionName = "1.1.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("boolean", "PHONE_EDITION", "true")
    }
    sourceSets {
        getByName("main") {
            java.srcDir(original.dir("main/java/io/nayuki/qrcodegen"))
            kotlin.srcDir(layout.buildDirectory.dir("shared/main").get().asFile)
            assets.srcDir(original.dir("main/assets"))
        }
        getByName("test") { kotlin.srcDir(layout.buildDirectory.dir("shared/test").get().asFile) }
        getByName("androidTest") { assets.srcDir(original.dir("androidTest/assets")) }
    }
    signingConfigs {
        create("distribution") {
            providers.environmentVariable("READER_KEYSTORE").orNull?.let { storeFile = file(it) }
            storePassword = providers.environmentVariable("READER_STORE_PASSWORD").orNull
            keyAlias = providers.environmentVariable("READER_KEY_ALIAS").orNull
            keyPassword = providers.environmentVariable("READER_KEY_PASSWORD").orNull
        }
    }
    buildTypes {
        getByName("debug") {
            applicationIdSuffix = ".testing"
            ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        }
        getByName("release") {
            signingConfig = signingConfigs.getByName("distribution")
            isMinifyEnabled = true
            isShrinkResources = true
            ndk { abiFilters += "arm64-v8a" }
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"),
                rootProject.file("../app/proguard-rules.pro"), rootProject.file("../app/compact-rules.pro"))
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
        isCoreLibraryDesugaringEnabled = true
    }
    packaging { resources.excludes += setOf("META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*") }
    testOptions { unitTests.isReturnDefaultValues = true }
}

androidComponents.onVariants { variant ->
    if (variant.isMinifyEnabled) {
        // Trade extraction at install time for a smaller download.
        variant.packaging.jniLibs.useLegacyPackaging.set(true)
        variant.packaging.dex.useLegacyPackaging.set(true)
        // R8 must discard the readers of these specific tables (see compact-rules.pro).
        variant.packaging.resources.excludes.add("org/bouncycastle/pqc/crypto/picnic/lowmc.properties")
        for (table in listOf("p434", "p503", "p610", "p751")) {
            variant.packaging.resources.excludes.add("org/bouncycastle/pqc/crypto/sike/$table.properties")
        }
    }
}

// Preserve published widget bytecode, omit the six proprietary Tapback animations.
// This reader has no messaging functionality. The symbol adapter is vector-only.
val widgetArchive by configurations.creating { isTransitive = false }
val readerWidgets = tasks.register<Zip>("readerWidgets") {
    from(provider { zipTree(widgetArchive.singleFile) })
    exclude("res/drawable*/glasmio_tapback_*")
    archiveFileName.set("glasmio-reader-ui-0.1.7.aar")
    destinationDirectory.set(layout.buildDirectory.dir("reader-widgets"))
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

dependencies {
    widgetArchive("io.github.neoruaa.glasmio:glasmio-ui:0.1.7@aar")
    implementation(files(readerWidgets.flatMap { it.archiveFile }))
    implementation("io.github.neoruaa.glasmio:glasmio-glass:0.1.7") {
        exclude(group = "io.github.neoruaa.glasmio", module = "glasmio-icons")
    }
    listOf("scaffold", "preference").forEach { name ->
        implementation("io.github.neoruaa.glasmio:glasmio-$name:0.1.7") {
            exclude(group = "io.github.neoruaa.glasmio", module = "glasmio-ui")
        }
    }
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation:1.12.1")
    implementation("androidx.compose.material3:material3:1.4.0")
    implementation("androidx.compose.material:material-icons-core:1.7.8")
    implementation("sh.calvin.reorderable:reorderable:3.1.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.fragment:fragment-ktx:1.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.9.0")
    implementation("androidx.room:room-runtime:2.7.1")
    implementation("androidx.room:room-ktx:2.7.1")
    ksp("androidx.room:room-compiler:2.7.1")
    implementation("androidx.datastore:datastore-preferences:1.1.7")
    implementation("org.readium.kotlin-toolkit:readium-shared:3.1.2")
    implementation("org.readium.kotlin-toolkit:readium-streamer:3.1.2")
    implementation("org.readium.kotlin-toolkit:readium-navigator:3.1.2")
    implementation("org.readium.kotlin-toolkit:readium-adapter-pdfium:3.1.2")
    implementation("com.github.marain87:AndroidPdfViewer:3.2.8")
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("net.sf.kxml:kxml2:2.3.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
}
