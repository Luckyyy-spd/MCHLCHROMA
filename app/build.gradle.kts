plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    id("com.google.gms.google-services")
}

android {
    namespace = "com.photobooth.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.photobooth.app"
        minSdk = 24
        targetSdk = 36
        versionCode = 3
        versionName = "CHROMA"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Inject API keys from gradle.properties (keeps secrets out of source code)
        buildConfigField("String", "HITPAY_API_KEY", "\"${project.findProperty("HITPAY_API_KEY") ?: ""}\"")
        buildConfigField("String", "IMAGEKIT_PRIVATE_KEY", "\"${project.findProperty("IMAGEKIT_PRIVATE_KEY") ?: ""}\"")
        buildConfigField("String", "IMAGEKIT_PUBLIC_KEY", "\"${project.findProperty("IMAGEKIT_PUBLIC_KEY") ?: ""}\"")
        buildConfigField("String", "IMGBB_API_KEY", "\"${project.findProperty("IMGBB_API_KEY") ?: ""}\"")
        buildConfigField("String", "LICENSE_SECRET_KEY", "\"${project.findProperty("LICENSE_SECRET_KEY") ?: ""}\"")
        buildConfigField("String", "FIREBASE_CUSTOM_DOMAIN", "\"${project.findProperty("FIREBASE_CUSTOM_DOMAIN") ?: ""}\"")
        // QR landing page base, e.g. "https://photos.example.com/p/". Blank = https://<firebase-project>.web.app/p/
        buildConfigField("String", "QR_LINK_BASE", "\"${project.findProperty("QR_LINK_BASE") ?: ""}\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlinOptions {
        jvmTarget = "11"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.ui.test.junit4)
    debugImplementation(libs.androidx.ui.tooling)
    debugImplementation(libs.androidx.ui.test.manifest)

    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("androidx.camera:camera-core:1.3.3")
    implementation("androidx.camera:camera-camera2:1.3.3")
    implementation("androidx.camera:camera-lifecycle:1.3.3")
    implementation("androidx.camera:camera-view:1.3.3")
    implementation("androidx.camera:camera-video:1.3.3")
    implementation("androidx.camera:camera-extensions:1.3.3")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("androidx.cardview:cardview:1.0.0")
    implementation("com.github.DantSu:ESCPOS-ThermalPrinter-Android:3.3.0")
    implementation("com.google.zxing:core:3.5.2")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    
    // Firebase
    implementation(platform("com.google.firebase:firebase-bom:32.7.0"))
    implementation("com.google.firebase:firebase-storage-ktx")
    implementation("com.google.firebase:firebase-functions-ktx")
    
    // PayMongo - HTTP client for API calls
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:logging-interceptor:4.12.0")
    implementation("com.google.code.gson:gson:2.10.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")

    // Persistent background QR upload queue (survives offline / app restart)
    implementation("androidx.work:work-runtime-ktx:2.9.1")
}