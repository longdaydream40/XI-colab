import java.io.File
import java.security.SecureRandom
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val repoRoot: File = rootProject.projectDir.parentFile.parentFile
val versionFile = File(repoRoot, "VERSION")
val appVersionName: String = if (versionFile.exists()) versionFile.readText().trim().ifEmpty { "1.4.3" } else "1.4.3"

// Persistent Release keystore stored in clients/android/.signing/ (gitignored)
val keystoreDir = File(rootProject.projectDir, ".signing")
val localKeystoreFile = File(keystoreDir, "xicolab_release.jks")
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

val ksStorePass: String = System.getenv("XICOLAB_KEYSTORE_PASS")?.takeIf { it.isNotBlank() }
    ?: ksProps.getProperty("storePassword")?.takeIf { it.isNotBlank() }
    ?: generateRandomSecret(24)
val ksKeyAlias: String = System.getenv("XICOLAB_KEY_ALIAS")?.takeIf { it.isNotBlank() }
    ?: ksProps.getProperty("keyAlias")?.takeIf { it.isNotBlank() }
    ?: "xicolab_release"
val ksKeyPass: String = System.getenv("XICOLAB_KEY_PASS")?.takeIf { it.isNotBlank() }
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
            "-dname", "CN=XIcolab Studio, OU=ComfyUI, O=XIcolab, L=Studio, ST=Studio, C=US"
        ).redirectErrorStream(true).start().waitFor()
        if (code == 0 && !keystorePropsFile.exists()) {
            Properties().apply {
                setProperty("storePassword", ksStorePass)
                setProperty("keyAlias", ksKeyAlias)
                setProperty("keyPassword", ksKeyPass)
            }.let { p ->
                keystorePropsFile.outputStream().use { p.store(it, "XIcolab Android Release Signing Key") }
                keystorePropsFile.setReadable(false, false)
                keystorePropsFile.setReadable(true, true)
            }
        }
    } catch (_: Exception) {
    }
}

android {
    namespace = "app.xicolab.studio"
    buildToolsVersion = "37.0.0"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.xicolab.studio"
        minSdk = 26
        targetSdk = 37
        versionCode = 20403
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
            java.directories.add(File(rootProject.projectDir, "sdk/src/main/java").absolutePath)
            assets.directories.add(layout.buildDirectory.dir("generated/workerAssets").get().asFile.absolutePath)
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

    implementation("androidx.browser:browser:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
}

val syncWorkerAssets by tasks.registering(Copy::class) {
    from(File(repoRoot, "comfy_backend/worker.py"))
    from(File(repoRoot, "comfy_backend/transfer.py"))
    into(layout.buildDirectory.dir("generated/workerAssets/worker"))
}

tasks.configureEach {
    if (name.startsWith("merge") && name.endsWith("Assets")) {
        dependsOn(syncWorkerAssets)
    }
}
