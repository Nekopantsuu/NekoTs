import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

/*
 * 버전은 한 곳에서만 정한다.
 *   배포: CI가 태그(v1.2.3)에서 뽑아 NEKO_VERSION=1.2.3 으로 넘긴다.
 *   로컬: gradle.properties 의 neko.version.
 * versionCode는 버전 이름에서 계산한다(1.2.3 → 10203). 따로 올릴 숫자가 없어야
 * "태그만 밀면 업데이트가 뜬다"가 성립한다. 그래서 각 자리는 0~99만 쓴다.
 */
val appVersionName: String =
    providers.environmentVariable("NEKO_VERSION").orNull?.takeIf { it.isNotBlank() }
        ?: providers.gradleProperty("neko.version").get()
val appVersionCode: Int = appVersionName.split(".").let { parts ->
    require(parts.size == 3 && parts.all { part -> part.toIntOrNull() in 0..99 }) {
        "버전은 1.2.3 꼴이어야 합니다(각 자리 0~99): $appVersionName"
    }
    parts[0].toInt() * 10_000 + parts[1].toInt() * 100 + parts[2].toInt()
}
val updateRepo: String = providers.gradleProperty("neko.updateRepo").get()

android {
    namespace = "com.kanenashitogeari.nekots"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.kanenashitogeari.nekots"
        minSdk = 26
        targetSdk = 37
        versionCode = appVersionCode
        versionName = appVersionName

        buildConfigField("String", "UPDATE_REPO", "\"$updateRepo\"")

        // 글자 인식 라이브러리가 CPU 종류마다 큰 네이티브 파일을 들고 온다. 요즘 폰은 전부 arm64라 그것만 싣는다
        // (전부 실으면 APK가 몇 배로 커지고, 앱 내 업데이트 때마다 그만큼 내려받는다).
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    signingConfigs {
        if (keystoreProperties.isNotEmpty()) {
            create("release") {
                storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // 배포판과 나란히 깔아 둘 수 있게 한다(서명이 달라 덮어쓰기가 안 된다).
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            optimization {
                enable = true
            }
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

// 서명 없는 배포 APK는 쓸모가 없다 — 깔린 앱과 서명이 달라 앱 내 업데이트가 설치 단계에서 실패한다.
tasks.matching { it.name == "packageRelease" }.configureEach {
    val signed = keystoreProperties.isNotEmpty()
    doFirst {
        check(signed) {
            "릴리스 빌드에 서명 정보가 없습니다. 프로젝트 루트에 keystore.properties 와 release.keystore 를 두세요(README 참고)."
        }
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    // 기기 안에서 글자 위치를 찾는다(번역은 LLM이 한다). 모델 파일이 APK에 들어 있어 Play 서비스 없이도 돈다.
    implementation(libs.mlkit.text.latin)
    implementation(libs.mlkit.text.japanese)
    implementation(libs.mlkit.text.chinese)
    implementation(libs.mlkit.text.korean)
    // 보조 글 검출 모델(assets/text_det.onnx)을 돌린다
    implementation(libs.onnxruntime.android)

    testImplementation(libs.junit)

    debugImplementation(libs.androidx.compose.ui.tooling)
}
