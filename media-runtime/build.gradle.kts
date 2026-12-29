plugins {
    id("com.android.library")
    kotlin("android")
}

android {
    namespace = "id.cukurikik.media"
    compileSdk = 34

    defaultConfig {
        minSdk = 23
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }

    kotlinOptions {
        jvmTarget = "1.8"
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    lint {
        abortOnError = false
    }
}

dependencies {
    val media3Version = "1.4.1"

    api(project(":core"))
    api("androidx.media3:media3-exoplayer:$media3Version")
    api("androidx.media3:media3-exoplayer-hls:$media3Version")
    api("androidx.media3:media3-ui:$media3Version")
    api("androidx.media3:media3-common:$media3Version")
    api("androidx.media3:media3-datasource-okhttp:$media3Version")
    api("androidx.media3:media3-database:$media3Version")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
}
