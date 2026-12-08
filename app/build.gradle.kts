plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.animeorganizer"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.animeorganizer"
        minSdk = 30
        targetSdk = 35
        versionCode = 32
        versionName = "1.19"

        // Solo procesadores de celular (ARM). Los x86 son para emuladores
        // y sumaban ~40 MB a la APK.
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    // Firma fija: si cada compilación usa una clave distinta, Android no deja actualizar
    // (hay que desinstalar y se borra la memoria de escaneo). La clave vive en los
    // secretos del repositorio, nunca en el código.
    val keystorePath = System.getenv("SIGNING_KEYSTORE")
    val fixedSigning = keystorePath != null && file(keystorePath).exists()
    if (fixedSigning) {
        signingConfigs {
            create("fixed") {
                storeFile = file(keystorePath!!)
                storePassword = System.getenv("SIGNING_PASSWORD")
                keyAlias = System.getenv("SIGNING_ALIAS") ?: "animeorganizer"
                keyPassword = System.getenv("SIGNING_PASSWORD")
            }
        }
    }

    buildTypes {
        // La APK que se publica es la de depuración: se optimiza con R8 para que pese menos.
        debug {
            if (fixedSigning) signingConfig = signingConfigs.getByName("fixed")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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
    }

    // El modelo se guarda sin comprimir dentro del APK: se copia más rápido
    // y se puede medir su tamaño sin descomprimirlo.
    androidResources {
        noCompress += "onnx"
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    // Permiso de Google (Drive y Fotos) con la cuenta del teléfono, para subir sin el menú "Compartir".
    implementation("com.google.android.gms:play-services-auth:21.3.0")

    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.20.0")
}
