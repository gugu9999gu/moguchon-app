import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 푸시: Firebase 콘솔에서 받은 google-services.json 을 이 폴더에 두면 켜진다 (없으면 푸시 없이 빌드됨)
if (file("google-services.json").exists()) apply(plugin = "com.google.gms.google-services")

// 업로드 키: ../secrets/keystore.properties (git 제외)
val secretsDir = rootProject.file("../secrets")
val keystoreProps = Properties().apply {
    val f = File(secretsDir, "keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "kr.co.moguchonforpet.app"
    compileSdk = 36

    defaultConfig {
        // 기존 스토어 앱과 같은 패키지명이어야 기존 설치 사용자가 "업데이트"로 받는다. 절대 바꾸지 말 것.
        applicationId = "com.imweb.appS2025102702bf3e352b8b5_3c5cc1838aba5"
        minSdk = 24 // 기존 앱과 동일. 올리면 구형 기기 사용자가 업데이트를 못 받는다.
        targetSdk = 36
        versionCode = 120001 // 출시할 때마다 올린다 (nachocode 마지막 버전은 112109)
        versionName = "2.0.1"
        buildConfigField("String", "START_URL", "\"https://moguchonforpet.co.kr/\"")
        // 로컬 시험: ./gradlew assembleDebug -PconfigUrl=http://127.0.0.1:8789/config (+ adb reverse tcp:8789 tcp:8789)
        val configUrl = findProperty("configUrl") ?: "https://mungsu-app-api.leehyosik.workers.dev/config"
        buildConfigField("String", "CONFIG_URL", "\"$configUrl\"")
        // 카카오톡으로 로그인: 카카오 앱 1276851 의 JavaScript 키. ../secrets/kakao.properties 의 jsKey (git 제외).
        // 없으면 기존처럼 카카오계정(아이디·비밀번호) 로그인으로 동작한다.
        val kakaoJsKey = Properties().apply {
            val f = File(secretsDir, "kakao.properties")
            if (f.exists()) f.inputStream().use { load(it) }
        }.getProperty("jsKey", "")
        buildConfigField("String", "KAKAO_JS_KEY", "\"$kakaoJsKey\"")
    }

    signingConfigs {
        if (keystoreProps.isNotEmpty()) {
            create("upload") {
                storeFile = File(secretsDir, keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("upload")
        }
    }

    buildFeatures { buildConfig = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("androidx.fragment:fragment-ktx:1.8.5") // Firebase 가 끌어오는 구버전 Fragment 를 올림 (registerForActivityResult 에 필요)
    implementation(platform("com.google.firebase:firebase-bom:33.7.0"))
    implementation("com.google.firebase:firebase-messaging")
}
