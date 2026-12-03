import java.io.File
import java.util.Properties
import java.net.URI

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

abstract class ValidatePaxSdk : DefaultTask() {
    @get:Input
    @get:Optional
    abstract val sdkDirectoryPath: Property<String>

    @TaskAction
    fun validate() {
        val sdk = checkNotNull(sdkDirectoryPath.orNull?.let(::File)) {
            "Configure pax.sdk.dir in local.properties or -PpaxSdkDir with the NeptuneLiteApi_V4.27.00_20260519 directory."
        }
        check(sdk.resolve("libs/NeptuneLiteApi_V4.27.00_20260519.jar").isFile) {
            "The configured PAX SDK does not contain the expected NeptuneLite 4.27.00 JAR."
        }
        for (abi in listOf("armeabi", "arm64-v8a")) {
            check(sdk.resolve("jniLibs/$abi/libDeviceConfig.so").isFile) {
                "The configured PAX SDK is missing jniLibs/$abi/libDeviceConfig.so."
            }
        }
    }
}

abstract class PreparePaxJniLibs : Sync() {
    @get:OutputDirectory
    abstract val nativeOutputDirectory: DirectoryProperty
}

abstract class GeneratePosNetworkConfig : DefaultTask() {
    @get:Input
    abstract val baseUrls: ListProperty<String>

    @get:Input
    abstract val additionalHttpHosts: ListProperty<String>

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        val endpointHttpHosts = baseUrls.get().filter(String::isNotBlank).mapNotNull { url ->
            val uri = URI(url.trim())
            uri.host.takeIf { uri.scheme.equals("http", ignoreCase = true) }
        }
        val configuredDomains = (endpointHttpHosts + additionalHttpHosts.get()).distinct().joinToString("\n") { host ->
            require(host.matches(Regex("[A-Za-z0-9.:-]+"))) { "Invalid POS hostname" }
            "<domain-config cleartextTrafficPermitted=\"true\"><domain includeSubdomains=\"false\">$host</domain></domain-config>"
        }
        val output = outputDirectory.file("xml/network_security_config.xml").get().asFile
        output.parentFile.mkdirs()
        output.writeText("""<?xml version="1.0" encoding="utf-8"?>
            <network-security-config>
                <base-config cleartextTrafficPermitted="false" />
                $configuredDomains
            </network-security-config>
        """.trimIndent())
    }
}

val localProperties = Properties().apply {
    val propertiesFile = rootProject.file("local.properties")
    if (propertiesFile.isFile) propertiesFile.inputStream().use { load(it) }
}
val paxSdkPath = providers.gradleProperty("paxSdkDir").orNull
    ?: localProperties.getProperty("pax.sdk.dir")
val paxSdkDirectory = paxSdkPath?.takeIf { it.isNotBlank() }?.let { rootProject.file(it) }
val posBaseUrl = providers.gradleProperty("posBaseUrl").orNull
    ?: localProperties.getProperty("pos.base.url", "")
val posTestingBaseUrl = providers.gradleProperty("posTestingBaseUrl").orNull
    ?: localProperties.getProperty("pos.testing.base.url", "")
val posSiteCode = localProperties.getProperty("pos.site.code", "").toIntOrNull() ?: 0
val posDebugSerial = localProperties.getProperty("pos.debug.serial", "")
val maintenanceKeyVerifier = localProperties.getProperty("pos.maintenance.master.verifier", "")
val posSaleSupportPriceCent = (providers.gradleProperty("posSaleSupportPriceCent").orNull
    ?: localProperties.getProperty("pos.sale.support.price.cent", "")).toIntOrNull()
    ?.takeIf { it >= 0 } ?: -1
fun buildConfigString(value: String) = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"")
    .replace("\n", "\\n").replace("\r", "\\r") + "\""
val generatePosNetworkConfig = tasks.register<GeneratePosNetworkConfig>("generatePosNetworkConfig") {
    baseUrls.set(listOf(posBaseUrl, posTestingBaseUrl))
    additionalHttpHosts.set(localProperties.getProperty("pos.http.hosts", "").split(',').map(String::trim).filter(String::isNotEmpty))
    outputDirectory.set(layout.buildDirectory.dir("generated/posNetworkConfig"))
}
val validatePaxSdk = tasks.register<ValidatePaxSdk>("validatePaxSdk") {
    group = "verification"
    if (paxSdkDirectory != null) sdkDirectoryPath.set(paxSdkDirectory.absolutePath)
}
val preparePaxJniLibs = tasks.register<PreparePaxJniLibs>("preparePaxJniLibs") {
    dependsOn(validatePaxSdk)
    nativeOutputDirectory.set(layout.buildDirectory.dir("generated/pax/jniLibs"))
    into(nativeOutputDirectory)
    if (paxSdkDirectory != null) {
        // The vendor ships ARM32 as armeabi; the A920 Pro uses armeabi-v7a.
        from(paxSdkDirectory.resolve("jniLibs/armeabi")) {
            include("libDeviceConfig.so")
            into("armeabi-v7a")
        }
        from(paxSdkDirectory.resolve("jniLibs/arm64-v8a")) {
            include("libDeviceConfig.so")
            into("arm64-v8a")
        }
    }
}

android {
    namespace = "com.novvan.pos"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.novvan.pos"
        minSdk = 29
        targetSdk = 37
        versionCode = 3
        versionName = "1.0.2"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "POS_BASE_URL", buildConfigString(posBaseUrl))
        buildConfigField("String", "POS_TESTING_BASE_URL", buildConfigString(posTestingBaseUrl))
        buildConfigField("String", "POS_MAINTENANCE_KEY_VERIFIER", buildConfigString(maintenanceKeyVerifier))
        buildConfigField("int", "POS_SITE_CODE", posSiteCode.toString())
        buildConfigField("int", "POS_SALE_SUPPORT_PRICE_CENT", posSaleSupportPriceCent.toString())
    }

    buildTypes {
        debug {
            buildConfigField("String", "POS_DEBUG_SERIAL", buildConfigString(posDebugSerial))
        }
        release {
            buildConfigField("String", "POS_DEBUG_SERIAL", "\"\"")
            // PAX Android 10 rejects Kotlin classes relocated by partial R8 optimization.
            isMinifyEnabled = false
        }
    }
    flavorDimensions += "terminal"
    productFlavors {
        create("standard") {
            dimension = "terminal"
            isDefault = paxSdkDirectory == null
        }
        create("pax") {
            dimension = "terminal"
            isDefault = paxSdkDirectory != null
            proguardFiles("src/pax/proguard-rules.pro")
            ndk {
                abiFilters += setOf("armeabi-v7a", "arm64-v8a")
            }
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
    packaging {
        jniLibs {
            // NeptuneLite's DexClassLoader searches applicationInfo.nativeLibraryDir.
            // The PAX library must be extracted there rather than loaded from the APK.
            useLegacyPackaging = true
        }
    }
}

androidComponents {
    onVariants(selector().all()) { variant ->
        variant.sources.res?.addGeneratedSourceDirectory(generatePosNetworkConfig) {
            it.outputDirectory
        }
    }
    onVariants(selector().withFlavor("terminal" to "pax")) { variant ->
        variant.sources.jniLibs?.addGeneratedSourceDirectory(preparePaxJniLibs) {
            it.nativeOutputDirectory
        }
    }
}

dependencies {
    if (paxSdkDirectory != null) {
        add("paxImplementation", files(paxSdkDirectory.resolve("libs/NeptuneLiteApi_V4.27.00_20260519.jar")))
    }
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.retrofit)
    implementation(libs.retrofit.serialization)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
