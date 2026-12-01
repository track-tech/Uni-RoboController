plugins {
    id("org.jetbrains.kotlin.jvm")
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    testImplementation(kotlin("test"))
    testRuntimeOnly("org.junit.jupiter:junit-jupiter-engine:5.10.2")
}

tasks.test {
    useJUnitPlatform()
    // 向量在仓库根的 protocol/vectors，测试从模块目录向上定位
    systemProperty("urc.repoRoot", rootProject.projectDir.parentFile.absolutePath)
}
