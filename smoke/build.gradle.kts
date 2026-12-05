plugins { id("com.android.application") }

// Smoke harness only. It must be signed with the Linkora host key so the
// release extension's host-signer pin accepts its Binder calls. Defaults to
// the local Android debug keystore that signed the installed Linkora build.
val hostKeystore = System.getenv("LINKORA_HOST_KEYSTORE")
    ?: "${System.getProperty("user.home")}/.android/debug.keystore"
val hostStorePassword = System.getenv("LINKORA_HOST_KEYSTORE_PASSWORD") ?: "android"
val hostKeyAlias = System.getenv("LINKORA_HOST_KEY_ALIAS") ?: "androiddebugkey"
val hostKeyPassword = System.getenv("LINKORA_HOST_KEY_PASSWORD") ?: hostStorePassword

android {
    namespace = "dev.hot0ri.linkora.smoke"
    compileSdk = 37
    defaultConfig {
        applicationId = "dev.hot0ri.linkora.smoke"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }
    signingConfigs {
        create("host") {
            storeFile = file(hostKeystore)
            storePassword = hostStorePassword
            keyAlias = hostKeyAlias
            keyPassword = hostKeyPassword
        }
    }
    buildTypes {
        debug { signingConfig = signingConfigs.getByName("host") }
        release { signingConfig = signingConfigs.getByName("host") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":contract"))
}
