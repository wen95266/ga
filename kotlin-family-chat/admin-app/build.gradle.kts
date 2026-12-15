plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

fun escapeBuildConfig(raw: String): String {
    return raw.replace("\\", "\\\\").replace("\"", "\\\"")
}

android {
    namespace = "com.familychat.admin"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.familychat.admin"
        minSdk = 26
        targetSdk = 35
        val resolvedVersionCode = providers.gradleProperty("APP_VERSION_CODE")
            .orElse(providers.environmentVariable("APP_VERSION_CODE"))
            .orNull?.trim()?.toIntOrNull() ?: 5
        val resolvedVersionName = providers.gradleProperty("APP_VERSION_NAME")
            .orElse(providers.environmentVariable("APP_VERSION_NAME"))
            .getOrElse("2.0.0")
            .ifBlank { "2.0.0" }
        versionCode = resolvedVersionCode
        versionName = resolvedVersionName

        val managerUrl = providers.gradleProperty("MANAGEMENT_PORTAL_URL")
            .orElse(providers.environmentVariable("MANAGEMENT_PORTAL_URL"))
            .getOrElse("https://v0v0.cc.cd")
            .ifBlank { "https://v0v0.cc.cd" }
        buildConfigField("String", "MANAGEMENT_PORTAL_URL", "\"${escapeBuildConfig(managerUrl)}\"")

        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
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

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += listOf(
                "META-INF/INDEX.LIST",
                "META-INF/io.netty.versions.properties",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE",
                "META-INF/LICENSE.txt",
                "META-INF/NOTICE",
                "META-INF/NOTICE.txt",
                "META-INF/*.SF",
                "META-INF/*.DSA",
                "META-INF/*.RSA",
                "META-INF/*.kotlin_module"
            )
        }
    }
}

dependencies {
    implementation(project(":member-core"))
}
