import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val xposedMetadata = Properties().apply {
    file("src/main/resources/META-INF/xposed/module.prop").inputStream().use { load(it) }
}

android {
    namespace = "io.github.watchlink"
    compileSdk = 37

    defaultConfig {
        // Java package stays io.github.watchlink (namespace) so source, R class and tests are
        // unaffected. Only the installed identity changes, which is what lets this fork coexist
        // with the original WatchLink: a different applicationId means a different app, different
        // RemotePreferences group, different CONTROL_RINGING permission and an independent LSPosed
        // scope binding.
        applicationId = "io.github.wenhelinlu.hyperwatchlink"
        minSdk = 26
        targetSdk = 37
        versionCode = 173
        versionName = "0.80.0"
        buildConfigField("int", "XPOSED_MIN_API", xposedMetadata.getProperty("minApiVersion"))
        buildConfigField("int", "XPOSED_TARGET_API", xposedMetadata.getProperty("targetApiVersion"))
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    signingConfigs {
        create("release") {
            // Credentials come from the environment (CI secrets) or a local keystore.properties
            // that is never committed. No secret is hardcoded here, so a fork can be built by
            // anyone; a signed release only needs the four values below to be present.
            val props = Properties().apply {
                val local = rootProject.file("keystore.properties")
                if (local.isFile) local.inputStream().use { load(it) }
            }
            fun value(key: String, env: String): String? =
                props.getProperty(key) ?: System.getenv(env)?.takeIf { it.isNotBlank() }

            val storePath = value("storeFile", "WATCHLINK_STORE_FILE")
            if (storePath != null) {
                storeFile = rootProject.file(storePath).let { if (it.isFile) it else file(storePath) }
                storePassword = value("storePassword", "WATCHLINK_STORE_PASSWORD")
                keyAlias = value("keyAlias", "WATCHLINK_KEY_ALIAS")
                keyPassword = value("keyPassword", "WATCHLINK_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            // Use the real signer when it resolved; otherwise fall back to the legacy debug-key
            // option so local builds keep working.
            val releaseSigner = signingConfigs.getByName("release")
            signingConfig = when {
                releaseSigner.storeFile != null -> releaseSigner
                providers.gradleProperty("watchlinkUseExistingSigner").orNull == "true" ->
                    signingConfigs.getByName("debug")
                else -> null
            }
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
}

dependencies {
    // Inspect native Clock alarm action method bodies before allowing remote actions.
    implementation("com.android.tools.smali:smali-dexlib2:3.0.10")
    // Official miuix Android artifact for the settings & diagnostics UI.
    implementation("top.yukonga.miuix.kmp:miuix-ui-android:0.9.4")
    // Optional ColorOS presentation; shares the existing settings and host control logic.
    implementation("io.github.suqi8.coui.kmp:coui-ui-android:2.1.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    // Provided by the LSPosed framework at runtime. Do not package into the APK.
    compileOnly("io.github.libxposed:api:102.0.0")
    // Used by the settings app for scope, running-target diagnostics, and RemotePreferences.
    implementation("io.github.libxposed:service:102.0.0")
    // JVM-only regression tests; Java 17 compatible and excluded from the APK.
    testImplementation("junit:junit:4.13.2")
}
