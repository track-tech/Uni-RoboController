plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.urc.controller"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "com.urc.controller"
        minSdk = 26
        targetSdk = 35
        versionCode = 20
        versionName = "0.1.0-m20"
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }

    // 模型资产单独放在 src/bundled/assets：
    // - debug 默认打包，可用 -PexcludeM20Assets=true 去掉（联调下载路径）；
    // - release 默认不打包，可用 -PincludeM20Assets=true 显式打回内置资产。
    val excludeM20Assets = providers.gradleProperty("excludeM20Assets")
        .orNull?.toBoolean() == true
    val includeM20Assets = providers.gradleProperty("includeM20Assets")
        .orNull?.toBoolean() == true
    sourceSets {
        getByName("debug") {
            assets.srcDirs(
                listOf("src/main/assets") +
                    if (excludeM20Assets) emptyList() else listOf("src/bundled/assets"),
            )
        }
        getByName("release") {
            assets.srcDirs(
                listOf("src/main/assets") +
                    if (includeM20Assets) listOf("src/bundled/assets") else emptyList(),
            )
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation(project(":core:protocol"))
    testImplementation("junit:junit:4.13.2")
    testImplementation(kotlin("test"))
}

tasks.withType<Test>().configureEach {
    systemProperty("urc.repoRoot", rootProject.projectDir.parentFile.absolutePath)
}
