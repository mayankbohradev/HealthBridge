plugins {
    alias(libs.plugins.android)
    alias(libs.plugins.compose)
}

// Only the public origin goes into the APK. A local build has no remote host.
val targetFile = rootProject.layout.projectDirectory.file("gateway/target.properties")
val gateway = providers.fileContents(targetFile).asText.orNull?.let { text ->
    val lines = text.lineSequence().map { it.trim() }.filter { it.startsWith("origin=") }
    val origin = lines.singleOrNull()?.removePrefix("origin=").orEmpty()
    val label = "[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?"
    require(Regex("https://$label[.]$label[.]workers[.]dev").matches(origin)) {
        "Check origin in gateway/target.properties. Use https://WORKER.SUBDOMAIN.workers.dev without a path."
    }
    origin
}.orEmpty()

android {
    namespace = "dev.healthbridge"
    compileSdk = 37
    defaultConfig {
        applicationId = "dev.healthbridge"
        buildConfigField("String", "GATEWAY", "\"$gateway\"")
        minSdk = 29
        targetSdk = 35
        versionCode = 12
        versionName = "4.5.0"
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions.unitTests.all {
        // Let the JDK test client actually send the Origin header to Ktor.
        it.systemProperty("sun.net.http.allowRestrictedHeaders", "true")
    }
    packaging.resources.excludes += setOf("META-INF/INDEX.LIST", "META-INF/io.netty.versions.properties")
}

check(fileTree("libs") { include("*.aar") }.files.singleOrNull()?.name == "samsung-health-data-api-1.1.0.aar") {
    "Install only samsung-health-data-api-1.1.0.aar in app/libs/. See README.md."
}

dependencies {
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar"))))
    implementation(libs.gson)
    implementation(libs.okhttp)
    // The Samsung AAR references Parceler while decoding Binder replies.
    implementation(libs.parcelize)
    implementation(libs.databinding)
    implementation(libs.connect)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material)
    implementation(libs.compose.ui)
    implementation(libs.activity)
    implementation(libs.lifecycle)
    implementation(libs.coroutines)
    implementation(libs.mcp)
    implementation(libs.ktor.cio)
    implementation(libs.ktor.negotiation)
    implementation(libs.ktor.json)
    testImplementation(libs.junit)
}
