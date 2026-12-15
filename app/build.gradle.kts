plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp")
}
// Keep the control channel and the sample library out of normal builds.
val readerPreview = providers.gradleProperty("readerPreview").orNull == "true"
val readerCompact = providers.gradleProperty("readerCompact").orNull == "true"
val readerPhoneRelease = providers.gradleProperty("readerPhoneRelease").orNull == "true"

android {
    namespace = "top.steeefanie.leafreader"
    compileSdk = 35
    defaultConfig {
        applicationId = "top.steeefanie.leafreader"
        minSdk = 24
        targetSdk = 35
        versionCode = 18
        versionName = "1.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("boolean", "PHONE_EDITION", "false")
    }
    buildFeatures {
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }
    kotlinOptions { jvmTarget = "17" }
    signingConfigs {
        getByName("debug") { storeFile = rootProject.file("build/debug.keystore") }
        create("distribution") {
            providers.environmentVariable("READER_KEYSTORE").orNull?.let { storeFile = file(it) }
            storePassword = providers.environmentVariable("READER_STORE_PASSWORD").orNull
            keyAlias = providers.environmentVariable("READER_KEY_ALIAS").orNull
            keyPassword = providers.environmentVariable("READER_KEY_PASSWORD").orNull
        }
    }
    buildTypes {
        create("phone") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".phone"
            matchingFallbacks += "debug"
            buildConfigField("boolean", "PHONE_EDITION", "true")
        }
        if (readerPreview) {
            create("preview") {
                initWith(getByName("phone"))
                applicationIdSuffix = ".preview"
                matchingFallbacks += "debug"
            }
            sourceSets.getByName("preview") {
                res.srcDir("src/phone/res")
                assets.srcDir("src/phone/assets")
            }
            create("paperPreview") {
                initWith(getByName("debug"))
                applicationIdSuffix = ".preview.paper"
                matchingFallbacks += "debug"
            }
            sourceSets.getByName("paperPreview") {
                java.srcDir("src/preview/java")
            }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("distribution")
            ndk { abiFilters += "arm64-v8a" }
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro", "compact-rules.pro")
        }
        // Both signing paths use identical source sets, R8 rules and native libraries.
        val deviceBuilds = buildList {
            if (readerCompact) addAll(listOf("paperCompact", "phoneCompact"))
            if (readerPhoneRelease) add("phoneRelease")
        }
        for (edition in deviceBuilds) {
            val phone = edition.startsWith("phone")
            create(edition) {
                initWith(getByName("release"))
                if (edition.endsWith("Compact")) signingConfig = signingConfigs.getByName("debug")
                matchingFallbacks += "release"
                if (phone) {
                    applicationIdSuffix = ".phone"
                    buildConfigField("boolean", "PHONE_EDITION", "true")
                }
            }
            if (phone) sourceSets.getByName(edition) {
                manifest.srcFile("src/phone/AndroidManifest.xml")
                res.srcDir("src/phone/res")
                assets.srcDir("src/phone/assets")
            }
        }
    }
    packaging { resources.excludes += setOf("META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*") }
    testOptions { unitTests.isReturnDefaultValues = true }
}
androidComponents.onVariants { variant ->
    if (variant.isMinifyEnabled) {
        // Trade extraction at install time for a smaller download.
        variant.packaging.jniLibs.useLegacyPackaging.set(true)
        // R8 must discard the readers of these specific tables (see compact-rules.pro).
        variant.packaging.resources.excludes.add("org/bouncycastle/pqc/crypto/picnic/lowmc.properties")
        for (table in listOf("p434", "p503", "p610", "p751")) {
            variant.packaging.resources.excludes.add("org/bouncycastle/pqc/crypto/sike/$table.properties")
        }
    }
}
dependencies {
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("androidx.fragment:fragment-ktx:1.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.9.0")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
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
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
}
