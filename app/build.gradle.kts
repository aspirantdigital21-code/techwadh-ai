plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "com.techwadh.ai"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.techwadh.ai"
        minSdk = 26
        targetSdk = 35
        versionCode = providers.gradleProperty("ciVersionCode").orElse("1").get().toInt()
        versionName = "0.1." + versionCode
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("io.noties.markwon:core:4.6.2")
    implementation("io.noties.markwon:ext-tables:4.6.2")
    testImplementation("junit:junit:4.13.2")
}
