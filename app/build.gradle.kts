import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
    alias(libs.plugins.google.services)
}

// ---- Secrets / local configuration (never committed) ----
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

/**
 * Maps API key resolution order:
 * 1. MAPS_API_KEY in local.properties
 * 2. MAPS_API_KEY environment variable
 * 3. api_key of the com.schoolbustracker.icc client in app/google-services.json (same Firebase project)
 */
fun resolveMapsKey(): String {
    localProps.getProperty("MAPS_API_KEY")?.takeIf { it.isNotBlank() }?.let { return it }
    System.getenv("MAPS_API_KEY")?.takeIf { it.isNotBlank() }?.let { return it }
    val gs = file("google-services.json")
    if (gs.exists()) {
        val text = gs.readText()
        val pkgIdx = text.indexOf("\"com.schoolbustracker.icc\"")
        if (pkgIdx >= 0) {
            val m = Regex("\"current_key\"\\s*:\\s*\"([^\"]+)\"").find(text, pkgIdx)
            if (m != null) return m.groupValues[1]
        }
    }
    return ""
}

fun signingValue(propKey: String, envKey: String): String? =
    keystoreProps.getProperty(propKey)?.takeIf { it.isNotBlank() } ?: System.getenv(envKey)?.takeIf { it.isNotBlank() }

android {
    namespace = "com.schoolbustracker.icc"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.schoolbustracker.icc"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        manifestPlaceholders["MAPS_API_KEY"] = resolveMapsKey()
        buildConfigField("String", "FUNCTIONS_REGION", "\"asia-south1\"")
        buildConfigField("String", "RTDB_URL", "\"https://school-bus-tracker-app-sanjay-default-rtdb.firebaseio.com\"")
        buildConfigField("boolean", "HAS_MAPS_KEY", (resolveMapsKey().isNotBlank()).toString())
    }

    signingConfigs {
        create("release") {
            val storePath = signingValue("storeFile", "SBT_KEYSTORE_FILE")
            if (storePath != null) {
                storeFile = rootProject.file(storePath)
                storePassword = signingValue("storePassword", "SBT_KEYSTORE_PASSWORD")
                keyAlias = signingValue("keyAlias", "SBT_KEY_ALIAS") ?: "sbt"
                keyPassword = signingValue("keyPassword", "SBT_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            val rel = signingConfigs.getByName("release")
            if (rel.storeFile != null) signingConfig = rel
        }
        debug {
            isMinifyEnabled = false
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
        viewBinding = true
        buildConfig = true
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.navigation.fragment)
    implementation(libs.androidx.navigation.ui)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.splashscreen)
    implementation(libs.androidx.swiperefresh)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play)
    implementation(libs.googleid)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play)

    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.firebase.firestore)
    implementation(libs.firebase.database)
    implementation(libs.firebase.messaging)
    implementation(libs.firebase.functions)

    implementation(libs.play.maps)
    implementation(libs.play.location)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
