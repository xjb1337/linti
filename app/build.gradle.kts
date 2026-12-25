plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

val appVersionCode = (project.findProperty("versionCode") as String?)?.toIntOrNull() ?: 33
val appVersionName = (project.findProperty("versionName") as String?) ?: "2.2.1"
val releaseStoreFile = System.getenv("ANDROID_KEYSTORE_FILE")
val releaseCertSha256 = (project.findProperty("releaseCertSha256") as String?)
    ?: System.getenv("RELEASE_CERT_SHA256")
    ?: ""

abstract class RoomSchemaApkArgumentProvider : CommandLineArgumentProvider {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val schemaApk: RegularFileProperty

    override fun asArguments(): Iterable<String> = listOf(
        "-Dlinti.test.schemaApk=${schemaApk.get().asFile.absolutePath}",
    )
}

// Robolectric 的资源 APK 不包含 unit-test assets，迁移测试将 schema 单独加载为测试资源包。
val roomSchemasTestApk by tasks.registering(Zip::class) {
    dependsOn(tasks.matching { it.name == "kspDebugKotlin" })
    mustRunAfter(tasks.matching { it.name == "kspReleaseKotlin" })
    from(layout.projectDirectory.dir("schemas")) { into("assets") }
    destinationDirectory.set(layout.buildDirectory.dir("generated/roomTestAssets"))
    archiveFileName.set("room-schemas.apk")
}
tasks.withType<Test>().configureEach {
    val schemaArgProvider = objects.newInstance(RoomSchemaApkArgumentProvider::class.java)
    schemaArgProvider.schemaApk.set(roomSchemasTestApk.flatMap { it.archiveFile })
    jvmArgumentProviders.add(schemaArgProvider)
}

// Release 包不包含 Compose 测试 Activity。仅在 JVM 测试中使用 Debug 的资源 APK，
// 让 Release 代码也能执行同一套 Robolectric UI 测试，不改变任何发布产物。
afterEvaluate {
    tasks.named<Test>("testReleaseUnitTest") {
        dependsOn("generateDebugUnitTestConfig", "packageDebugUnitTestForUnitTest")
        val debugTestConfig = layout.buildDirectory.dir("intermediates/unit_test_config_directory/debugUnitTest/generateDebugUnitTestConfig/out")
        classpath = files(debugTestConfig) + classpath
    }
    // 防止并行执行 kspDebugKotlin 与 kspReleaseKotlin 时同时覆写导出的 Room schema JSON。
    tasks.matching { it.name == "kspReleaseKotlin" }.configureEach {
        mustRunAfter(tasks.matching { it.name == "kspDebugKotlin" })
    }
}

android {
    namespace = "com.xjb.linti"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.xjb.linti"
        minSdk = 26
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersionName

        val escapedCertWhitelist = releaseCertSha256.replace("\\", "\\\\").replace("\"", "\\\"")
        buildConfigField("String", "RELEASE_CERT_SHA256", "\"$escapedCertWhitelist\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables.useSupportLibrary = true
    }

    signingConfigs {
        if (releaseStoreFile != null) {
            create("release") {
                storeFile = file(releaseStoreFile)
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ANDROID_KEY_ALIAS")
                keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            if (releaseStoreFile != null) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
        allWarningsAsErrors = true
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.maxHeapSize = "1536m"
            // 单元测试必须封闭：MockWebServer 走 loopback，绝不经过系统代理
            it.systemProperty("http.nonProxyHosts", "*")
            it.systemProperty("https.nonProxyHosts", "*")
        }
    }

    sourceSets {
        getByName("androidTest").assets.srcDir("$projectDir/schemas")
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/DEPENDENCIES"
            excludes += "/META-INF/LICENSE*"
            excludes += "/META-INF/NOTICE*"
            excludes += "org/bouncycastle/pqc/**"
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.09.03"))

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.navigation:navigation-compose:2.8.3")

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("dev.chrisbanes.haze:haze:1.0.2")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    testImplementation("androidx.room:room-testing:2.6.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("com.squareup.okhttp3:okhttp-tls:4.12.0")
    testImplementation(platform("androidx.compose:compose-bom:2024.09.03"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("androidx.test:core-ktx:1.6.1")
    testImplementation("org.robolectric:robolectric:4.13")

    androidTestImplementation("androidx.room:room-testing:2.6.1")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation(platform("androidx.compose:compose-bom:2024.09.03"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    androidTestImplementation("com.squareup.okhttp3:okhttp-tls:4.12.0")

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
