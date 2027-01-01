plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// 署名固定: CIごとにデバッグ鍵が新規生成されると署名が変わり
// 上書きインストールできなくなるため、固定のデバッグ用キーストアを使う。
// バイナリをリポジトリに置けない事情から base64 テキスト
// (app/debug.keystore.b64、keytool生成PKCS12) で同梱し構成時にデコードする。
// これは試作アプリのデバッグ署名専用で、公開リポジトリに置く前提。
// 正式配布時は必ず別鍵にすること。
val debugKeystoreFile = file("build/debug.keystore")
val debugKeystoreB64 = file("debug.keystore.b64")

tasks.register<org.gradle.api.tasks.Exec>("decodeDebugKeystore") {
    workingDir = projectDir
    commandLine(
        "sh", "-c",
        "mkdir -p build && base64 -d debug.keystore.b64 > build/debug.keystore",
    )
}
tasks.matching { it.name.startsWith("validateSigning") || it.name == "preBuild" }
    .configureEach { dependsOn("decodeDebugKeystore") }

android {
    namespace = "com.example.nazoriflick"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.nazoriflick"
        minSdk = 26
        targetSdk = 35
        versionCode = 7
        versionName = "0.2.5"
    }

    signingConfigs {
        create("debugFixed") {
            storeFile = debugKeystoreFile
            storeType = "PKCS12"
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debugFixed")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debugFixed")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.core.ktx)
}
