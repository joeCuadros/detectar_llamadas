plugins { id("com.android.library") }
android {
    namespace = "com.app.semanticbridge"
    compileSdk = 37
    defaultConfig { minSdk = 24 }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_11; targetCompatibility = JavaVersion.VERSION_11 }
}
dependencies { compileOnly("com.google.ai.edge.litertlm:litertlm-android:0.17.1") }
