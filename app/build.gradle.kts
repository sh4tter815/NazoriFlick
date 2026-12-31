plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.example.nazoriflick"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.nazoriflick"
        minSdk = 26
        targetSdk = 35
        versionCode = 3
        versionName = "0.2.1"
    }

    // 署名固定: CIごとにデバッグ鍵が新規生成されると署名が変わり
    // 上書きインストールできなくなるため、固定のデバッグ用キーストアを使う。
    // バイナリをリポジトリに置けない事情から base64 テキスト
    // (app/debug.keystore.b64) で同梱し、構成時にデコードする。
    // これは試作アプリのデバッグ署名専用で、公開リポジトリに置く前提。
    // 正式配布時は必ず別鍵にすること。
    signingConfigs {
        create("debugFixed") {
            val b64File = file("debug.keystore.b64")
            val ksFile = layout.buildDirectory.file("debug.keystore").get().asFile
            if (b64File.exists()) {
                ksFile.parentFile.mkdirs()
                ksFile.writeBytes(
                    java.util.Base64.getMimeDecoder().decode(b64File.readText())
                )
            }
            storeFile = ksFile
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
            storeType = "pkcs12"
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
