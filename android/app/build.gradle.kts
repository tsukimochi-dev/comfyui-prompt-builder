plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.tsukimochi.comfyviewer"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.tsukimochi.comfyviewer"
        minSdk = 26
        targetSdk = 34
        versionCode = 7
        versionName = "3.4"
        // ML Kit 翻訳のネイティブライブラリが1ABIあたり約17MBあるので、スマホ(arm64)とエミュレータ(x86_64)だけ入れる
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }
    buildTypes {
        // APK を 25MB 未満にするため debug でも R8 で縮める（難読化はしない）
        debug {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        release { isMinifyEnabled = false }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.10" }
    packaging {
        resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" }
        // .so を圧縮して入れる（インストール時に展開される）
        jniLibs { useLegacyPackaging = true }
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.systemProperty("roborazzi.test.record", "true")
            it.systemProperty("robolectric.graphicsMode", "NATIVE")
            // E2E（Robolectric＋ローカルのモック）は -Pe2e を付けたときだけ
            if (!project.hasProperty("e2e")) it.exclude("**/e2e/**")
            // モックのポート（既定 8188。-PmockPort=8288 で変えられる。どちらも 127.0.0.1 だけ）
            it.systemProperty("mock.port", (project.findProperty("mockPort") ?: "8188").toString())
            it.maxHeapSize = "3g"
            // v3.3: Robolectric で ParcelFileDescriptor（MediaStore の書き込み）を使うため
            it.jvmArgs("--add-opens", "java.base/java.io=ALL-UNNAMED")
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.02.00")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.activity:activity-compose:1.8.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.7.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.coil-kt:coil-compose:2.5.0")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
    // 端末内翻訳（プロンプトは端末の外に出ない。最初に言語モデルを1回だけダウンロード）
    implementation("com.google.mlkit:translate:17.0.3")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20231013")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.7.3")
    // 画面のE2E確認（JVM上のAndroid＝Robolectric、スクショ＝Roborazzi）
    testImplementation("org.robolectric:robolectric:4.11.1")
    testImplementation("androidx.test:core-ktx:1.5.0")
    testImplementation("androidx.test.ext:junit-ktx:1.1.5")
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.7.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.7.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-junit-rule:1.7.0")
}
