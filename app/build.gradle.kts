plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// URL do manifesto JSON de atualizações.
// Padrão: assets da última release no GitHub; pode ser trocada com -PvnaUpdateUrl=... no build.
val defaultUpdateManifestUrl =
    "https://github.com/danielbernardini-pp5ft/vna-acessivel-android/releases/latest/download/update.json"
val updateManifestUrl = (project.findProperty("vnaUpdateUrl") as String?)?.trim()?.takeIf { it.isNotEmpty() }
    ?: defaultUpdateManifestUrl
val escapedUpdateManifestUrl = updateManifestUrl.replace("\\", "\\\\").replace("\"", "\\\"")
// URL do serviço de relatórios de erro (Worker no Cloudflare).
// Padrão: Worker do projeto; pode ser trocada com -PvnaDiagnosticsUrl=... ou VNA_DIAGNOSTICS_URL.
val defaultDiagnosticsEndpoint =
    "https://vna-acessivel-diagnostics.antennalab.workers.dev/v1/reports"
val diagnosticsEndpoint = (project.findProperty("vnaDiagnosticsUrl") as String?)?.trim()?.takeIf { it.isNotEmpty() }
    ?: System.getenv("VNA_DIAGNOSTICS_URL")?.trim()?.takeIf { it.isNotEmpty() }
    ?: defaultDiagnosticsEndpoint
val escapedDiagnosticsEndpoint = diagnosticsEndpoint.replace("\\", "\\\\").replace("\"", "\\\"")
val vnaVersionCode = (project.findProperty("vnaVersionCode") as String?)?.toIntOrNull() ?: 13
val vnaVersionName = (project.findProperty("vnaVersionName") as String?)?.trim()?.takeIf { it.isNotEmpty() } ?: "0.4.10"

android {
    namespace = "br.org.vnaacessivel"
    compileSdk = 34

    defaultConfig {
        applicationId = "br.org.vnaacessivel"
        minSdk = 26
        targetSdk = 34
        versionCode = vnaVersionCode
        versionName = vnaVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "UPDATE_MANIFEST_URL", "\"$escapedUpdateManifestUrl\"")
        buildConfigField("String", "DIAGNOSTICS_ENDPOINT", "\"$escapedDiagnosticsEndpoint\"")
    }

    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        release {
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

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.activity:activity-ktx:1.9.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")

    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:rules:1.6.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
    androidTestImplementation("androidx.test.espresso:espresso-accessibility:3.6.1")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
}
