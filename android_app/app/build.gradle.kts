import java.io.File
import java.security.SecureRandom
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val repoRoot: File = rootProject.projectDir.parentFile
val versionFile = File(repoRoot, "VERSION")
val appVersionName: String = if (versionFile.exists()) versionFile.readText().trim().ifEmpty { "2.0.0" } else "2.0.0"

// Persistent Release keystore stored in android_app/.signing/ (survives `rm -rf build` & `./gradlew clean`)
val keystoreDir = File(rootProject.projectDir, ".signing")
val localKeystoreFile = File(keystoreDir, "easycolab_release.jks")
val keystorePropsFile = File(keystoreDir, "keystore.properties")
val ksProps = Properties().apply {
    if (keystorePropsFile.exists()) {
        keystorePropsFile.inputStream().use { load(it) }
    }
}

fun generateRandomSecret(len: Int = 24): String {
    val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
    val rng = SecureRandom()
    return (1..len).map { alphabet[rng.nextInt(alphabet.length)] }.joinToString("")
}

val ksStorePass: String = System.getenv("EASYCOLAB_KEYSTORE_PASS")
    ?: ksProps.getProperty("storePassword")?.takeIf { it.isNotBlank() }
    ?: generateRandomSecret(24)
val ksKeyAlias: String = System.getenv("EASYCOLAB_KEY_ALIAS")
    ?: ksProps.getProperty("keyAlias")?.takeIf { it.isNotBlank() }
    ?: "easycolab_release"
val ksKeyPass: String = System.getenv("EASYCOLAB_KEY_PASS")
    ?: ksProps.getProperty("keyPassword")?.takeIf { it.isNotBlank() }
    ?: ksStorePass

if (!localKeystoreFile.exists()) {
    keystoreDir.mkdirs()
    val javaHome = System.getProperty("java.home")
    val keytoolBin = File(javaHome, "bin/keytool").takeIf { it.exists() }?.absolutePath ?: "keytool"
    try {
        val code = ProcessBuilder(
            keytoolBin, "-genkeypair", "-v",
            "-storetype", "PKCS12",
            "-keystore", localKeystoreFile.absolutePath,
            "-alias", ksKeyAlias,
            "-keyalg", "RSA", "-keysize", "2048", "-validity", "10000",
            "-storepass", ksStorePass, "-keypass", ksKeyPass,
            "-dname", "CN=EasyColab Studio, OU=ComfyUI, O=EasyColab, L=Studio, ST=Studio, C=US"
        ).redirectErrorStream(true).start().waitFor()
        if (code == 0 && !keystorePropsFile.exists()) {
            Properties().apply {
                setProperty("storePassword", ksStorePass)
                setProperty("keyAlias", ksKeyAlias)
                setProperty("keyPassword", ksKeyPass)
            }.let { p ->
                keystorePropsFile.outputStream().use { p.store(it, "EasyColab Android Release Signing Key (Keep Backup!)") }
                keystorePropsFile.setReadable(false, false)
                keystorePropsFile.setReadable(true, true)
            }
        }
    } catch (_: Exception) {
    }
}

android {
    namespace = "app.easycolab.studio"
    buildToolsVersion = "37.0.0"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.easycolab.studio"
        minSdk = 26
        targetSdk = 37
        versionCode = 20001
        versionName = appVersionName
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    signingConfigs {
        create("localRelease") {
            if (localKeystoreFile.exists()) {
                storeFile = localKeystoreFile
                storePassword = ksStorePass
                keyAlias = ksKeyAlias
                keyPassword = ksKeyPass
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = if (localKeystoreFile.exists()) {
                signingConfigs.getByName("localRelease")
            } else {
                signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isMinifyEnabled = false
        }
    }

    sourceSets {
        getByName("main") {
            // Directly include the canonical EasyColab ComfyUI v1 Android client library
            java.directories.add(File(repoRoot, "clients/android/src/main/java").absolutePath)
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests {
            isReturnDefaultValues = true
        }
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")

    implementation("androidx.compose.ui:ui:1.12.1")
    implementation("androidx.compose.ui:ui-graphics:1.12.1")
    implementation("androidx.compose.ui:ui-tooling-preview:1.12.1")
    implementation("androidx.compose.foundation:foundation:1.12.1")
    implementation("androidx.compose.animation:animation:1.12.1")
    implementation("androidx.compose.material3:material3:1.5.0-alpha29")
    implementation("androidx.compose.material:material-icons-extended:1.6.1")

    constraints {
        implementation("androidx.compose.material:material-ripple:1.12.1")
        implementation("androidx.navigationevent:navigationevent-compose:1.2.0")
    }

    // Chrome Custom Tabs / System Browser for 2-step Google OAuth
    implementation("androidx.browser:browser:1.9.0")

    // Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    // JVM Unit Tests (runs offline without emulator)
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
}
