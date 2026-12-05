plugins { id("com.android.library") }
android {
    namespace = "top.linkora.module.contract"
    compileSdk = 37
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { aidl = true }
}
dependencies { testImplementation("junit:junit:4.13.2") }

