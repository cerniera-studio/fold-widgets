plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.fergusonconsultancy.foldwidgets"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.fergusonconsultancy.foldwidgets"
        // Android 12: sized widget layouts, layout changes from code, and tinting a progress line
        minSdk = 31
        // Android 16: what Google Play asks of new apps since 31 Aug 2026
        targetSdk = 36
        // Each GitHub build gets a higher number so it installs as an update
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "1.0." + (System.getenv("GITHUB_RUN_NUMBER") ?: "0")
    }

    // One fixed key for every build, so new APKs install over the old one (new key 23 Nov 2026).
    // The key file is encrypted; its password lives only in the cerniera-studio org secret
    // CERNIERA_SIGNING_PASSWORD, which the build workflow passes in. Without it (a local build)
    // Android's own debug key is used, and that APK will not install over the phone's copy.
    val signingPassword = System.getenv("CERNIERA_SIGNING_PASSWORD")
    //
    // Google Play's builds are signed only from the environment, with the upload key held in the repo's
    // GitHub secrets (the same four names as Cielo). No Play key is ever kept in the repo. Without all
    // four the bundle is built unsigned: fine for checks, not for upload.
    val releaseStoreFile = System.getenv("RELEASE_STORE_FILE")
    val releaseStorePassword = System.getenv("RELEASE_STORE_PASSWORD")
    val releaseKeyAlias = System.getenv("RELEASE_KEY_ALIAS")
    val releaseKeyPassword = System.getenv("RELEASE_KEY_PASSWORD")
    val canSignRelease = listOf(releaseStoreFile, releaseStorePassword, releaseKeyAlias, releaseKeyPassword).none { it.isNullOrBlank() }
    signingConfigs {
        if (canSignRelease) create("release") {
            storeFile = file(releaseStoreFile!!)
            storePassword = releaseStorePassword
            keyAlias = releaseKeyAlias
            keyPassword = releaseKeyPassword
        }
        if (!signingPassword.isNullOrBlank()) getByName("debug") {
            storeFile = rootProject.file("signing/fold-widgets-2026.p12")
            storeType = "pkcs12"
            storePassword = signingPassword
            keyAlias = "foldwidgets"
            keyPassword = signingPassword
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (canSignRelease) signingConfig = signingConfigs.getByName("release")
        }
    }

    // Two versions of one app (23 Dec 2026). "sideload" is the one Officina installs, with everything:
    // all-files access (the glass reads the wallpaper) and live mode (an accessibility service). "play" is
    // Google Play's, built without either: its glass takes the wallpaper's colours, or an image you choose.
    flavorDimensions += "store"
    productFlavors {
        create("sideload") { dimension = "store"; isDefault = true }
        create("play") { dimension = "store" }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        resources { excludes += setOf("META-INF/LICENSE.md", "META-INF/NOTICE.md", "META-INF/LICENSE", "META-INF/NOTICE", "META-INF/*.SF") }
    }
}

dependencies {
    implementation(project(":kit"))
    // Settings: edge to edge, and picking an image, the current way
    implementation("androidx.activity:activity:1.9.3")
    testImplementation("junit:junit:4.13.2")
    // Unisono: the forecast parse is tested on the JVM, where Android's org.json is only a stub
    testImplementation("org.json:json:20240303")
}
