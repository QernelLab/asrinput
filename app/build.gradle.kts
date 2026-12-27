import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

fun property(name: String) = providers.gradleProperty(name).get()

android {
    namespace = "dev.notune.transcribe"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "io.github.qernellab.asrinput"  // can never change once the app is on Google Play
        minSdk = 26
        targetSdk = 36
        versionCode = property("app.versionCode").toInt()
        versionName = property("app.versionName")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
        externalNativeBuild {
            cmake {
                arguments += listOf("-DANDROID_STL=c++_static")
                targets += "asrinput"
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    // Google Play would leave out all languages that the phone does not use, but Android lets
    // people choose another one for this app, and the app cannot load it later.
    bundle.language.enableSplit = false

    androidResources {
        noCompress += "tzgz"
        generateLocaleConfig = true
    }

    // tools/release.sh passes the key in; without it release builds stay unsigned.
    val keystore = providers.environmentVariable("KEYSTORE_FILE").orNull
    if (keystore != null) {
        signingConfigs.create("release") {
            storeFile = file(keystore)
            storePassword = providers.environmentVariable("STORE_PASS").get()
            keyAlias = providers.environmentVariable("KEY_ALIAS").get()
            keyPassword = providers.environmentVariable("KEY_PASS").get()
        }
    }
    buildTypes {
        // Next to the released app on the same phone.
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
            ndk.debugSymbolLevel = "SYMBOL_TABLE"
            vcsInfo.include = false  // the same APK from the same source, wherever it is built
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging {
        resources.excludes += listOf("META-INF/*.version", "META-INF/**/LICENSE*", "kotlin/**", "DebugProbesKt.bin")
    }
    // Keeps the APK identical between builds (F-Droid checks this).
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
    lint {
        disable += listOf("ObsoleteSdkInt", "GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion")
        warningsAsErrors = false
        abortOnError = true
    }
    testOptions.unitTests.isReturnDefaultValues = true
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

// A build without its model would only fail on the phone.
val checkModel = tasks.register("checkModel") {
    val models = listOf("included.tzgz", "vad.tzgz").map { file("src/main/assets/model/$it") }
    doLast {
        check(models.all { it.isFile }) { "The speech model is missing. Run tools/fetch_model.sh first." }
    }
}
tasks.matching { it.name.matches(Regex("(merge|package).*Assets")) }.configureEach { dependsOn(checkModel) }

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.compose.ui)
    implementation(libs.activity.compose)
    implementation(libs.core.ktx)
    implementation(libs.lifecycle.compose)
    implementation(libs.savedstate)
    implementation(libs.coroutines)
    debugImplementation(libs.compose.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.json)  // Android has it built in, the tests on the computer do not
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.test.ext)
    androidTestImplementation(libs.uiautomator)
}
