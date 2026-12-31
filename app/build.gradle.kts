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
    // 上書きインストールできなくなるため、固定のデバッグ用鍵を使う。
    // 鍵と証明書はPEMテキスト (app/debug-signing/) で同梱し、構成時に
    // JavaのKeyStore APIでPKCS12キーストアを生成する。
    // これは試作アプリのデバッグ署名専用で、公開リポジトリに置く前提。
    // 正式配布時は必ず別鍵にすること。
    signingConfigs {
        create("debugFixed") {
            val ksFile = layout.buildDirectory.file("debug.keystore").get().asFile
            val certPem = file("debug-signing/cert.pem")
            val keyPem = file("debug-signing/key.pem")
            if (certPem.exists() && keyPem.exists()) {
                fun pemBody(f: java.io.File): ByteArray =
                    java.util.Base64.getMimeDecoder().decode(
                        f.readText()
                            .replace(Regex("-----[^-]+-----"), "")
                            .replace(Regex("\\s"), "")
                    )
                val cert = java.security.cert.CertificateFactory.getInstance("X.509")
                    .generateCertificate(java.io.ByteArrayInputStream(pemBody(certPem)))
                val key = java.security.KeyFactory.getInstance("RSA")
                    .generatePrivate(
                        java.security.spec.PKCS8EncodedKeySpec(pemBody(keyPem))
                    )
                val ks = java.security.KeyStore.getInstance("PKCS12")
                ks.load(null, null)
                ks.setKeyEntry(
                    "androiddebugkey", key, "android".toCharArray(), arrayOf(cert)
                )
                ksFile.parentFile.mkdirs()
                java.io.FileOutputStream(ksFile).use { out ->
                    ks.store(out, "android".toCharArray())
                }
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
