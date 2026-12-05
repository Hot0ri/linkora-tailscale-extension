plugins { id("com.android.application") }
android {
    namespace = "dev.example.linkora.extension.sample"
    compileSdk = 37
    defaultConfig {
        applicationId = "dev.example.linkora.extension.sample"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }
    buildTypes { release { isMinifyEnabled = false } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
dependencies { implementation(project(":contract")) }

