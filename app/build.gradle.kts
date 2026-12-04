import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.lyriq.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.lyriq.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 11
        versionName = "1.10"
    }

    // Release signing comes from keystore.properties (git-ignored). Without it, release
    // builds fall back to the debug key so anyone can still build the project.
    val ksProps = rootProject.file("keystore.properties").takeIf { it.exists() }?.let { f ->
        Properties().apply { f.inputStream().use { load(it) } }
    }
    signingConfigs {
        if (ksProps != null) create("release") {
            storeFile = rootProject.file(ksProps.getProperty("storeFile"))
            storePassword = ksProps.getProperty("storePassword")
            keyAlias = ksProps.getProperty("keyAlias")
            keyPassword = ksProps.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    packaging {
        resources { excludes += setOf("META-INF/**", "kotlin/**", "DebugProbesKt.bin") }
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { test ->
                // vt.* properties drive VideoTest (title, time range, output dir)
                System.getProperties().forEach { (k, v) -> if (k.toString().startsWith("vt.")) test.systemProperty(k.toString(), v) }
                // Optional pre-downloaded Robolectric jars (set LYRIQ_RDEPS) for offline runs
                System.getenv("LYRIQ_RDEPS")?.let {
                    test.systemProperty("robolectric.offline", "true")
                    test.systemProperty("robolectric.dependency.dir", it)
                }
            }
        }
    }
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.robolectric:robolectric:4.14.1")
}
