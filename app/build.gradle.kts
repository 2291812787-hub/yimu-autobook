plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "top.webchangming.yimubook"
    compileSdk = 34

    defaultConfig {
        applicationId = "top.webchangming.yimubook"
        minSdk = 26
        targetSdk = 34
        versionCode = 31
        versionName = "3.1-overlay-perm"

        // 从 CI secret 注入，不进代码库
        val mcpUrl = System.getenv("MCP_URL") ?: "http://192.168.31.226:8067/mcp"
        val mcpToken = System.getenv("MCP_TOKEN") ?: ""
        buildConfigField("String", "MCP_URL", "\"$mcpUrl\"")
        buildConfigField("String", "MCP_TOKEN", "\"$mcpToken\"")
    }

    signingConfigs {
        create("fixed") {
            storeFile = file("yimu.jks")
            storePassword = "yimu2026"
            keyAlias = "yimu"
            keyPassword = "yimu2026"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("fixed")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("fixed")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.json:json:20240303")
    testImplementation("junit:junit:4.13.2")
    // 本地离线中文 OCR
}