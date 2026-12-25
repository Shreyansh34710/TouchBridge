plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.touchbridge.app"
    compileSdk = 36

    defaultConfig {
        minSdk = 29
        targetSdk = 36
        versionCode = 7
        versionName = "1.1.0-unified-personal"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    flavorDimensions += "role"
    productFlavors {
        create("unified") {
            dimension = "role"
            applicationId = "com.touchbridge.app"
            resValue("string", "app_name", "TouchBridge")
            buildConfigField("String", "APP_ROLE", "\"UNIFIED\"")
            buildConfigField("boolean", "DIAGNOSTICS_ENABLED", "true")
        }
        create("controller") {
            dimension = "role"
            applicationId = "com.touchbridge.controller"
            resValue("string", "app_name", "TouchBridge Controller")
            buildConfigField("String", "APP_ROLE", "\"CONTROLLER\"")
            buildConfigField("boolean", "DIAGNOSTICS_ENABLED", "false")
        }
        create("receiver") {
            dimension = "role"
            applicationId = "com.touchbridge.receiver"
            resValue("string", "app_name", "TouchBridge Receiver")
            buildConfigField("String", "APP_ROLE", "\"RECEIVER\"")
            buildConfigField("boolean", "DIAGNOSTICS_ENABLED", "false")
        }
        create("diagnostic") {
            dimension = "role"
            applicationId = "com.touchbridge.app"
            resValue("string", "app_name", "TouchBridge Diagnostics")
            buildConfigField("String", "APP_ROLE", "\"DIAGNOSTIC\"")
            buildConfigField("boolean", "DIAGNOSTICS_ENABLED", "true")
        }
    }

    sourceSets {
        getByName("unified") {
            java.srcDir("src/controllerShared/java")
            java.srcDir("src/receiverShared/java")
            res.srcDir("src/receiverShared/res")
        }
        getByName("controller") {
            java.srcDir("src/controllerShared/java")
        }
        getByName("receiver") {
            java.srcDir("src/receiverShared/java")
            res.srcDir("src/receiverShared/res")
        }
        getByName("testUnified") {
            java.srcDir("src/testController/java")
            java.srcDir("src/testReceiverShared/java")
        }
        getByName("diagnostic") {
            java.srcDir("src/receiverShared/java")
            res.srcDir("src/receiverShared/res")
        }
        getByName("testReceiver") {
            java.srcDir("src/testReceiverShared/java")
        }
        getByName("testDiagnostic") {
            java.srcDir("src/testReceiverShared/java")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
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

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

androidComponents {
    beforeVariants { variantBuilder ->
        val isDiagnostic = variantBuilder.productFlavors.any { it.second == "diagnostic" }
        if (isDiagnostic && variantBuilder.buildType == "release") {
            variantBuilder.enable = false
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.java.websocket)
    implementation(libs.zxing.core)
    "controllerImplementation"(libs.zxing.android.embedded)
    "unifiedImplementation"(libs.zxing.android.embedded)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)

    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
