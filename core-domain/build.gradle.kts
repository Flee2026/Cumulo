// T00：领域内核 —— 纯 JVM，零 Android 依赖（SDD §5.10 / STP §4）。
// 任何 android.* / androidx.* 依赖进入本模块即为回归，CI 的 :core-domain:test 会失败。
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        // 领域层禁止隐式平台差异
        freeCompilerArgs.add("-Xjvm-default=all")
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

// 跨语言 golden fixture 已随 Rust 实现一起删除；数值边界改由
// `DimensionValueTest` 的显式断言钉住。

tasks.named<Test>("test") {
    useJUnitPlatform()
    // 固定时区与语言，避免本机环境影响日界/格式化断言（STP §4）
    systemProperty("user.timezone", "UTC")
    systemProperty("user.language", "en")
    systemProperty("user.country", "US")
    testLogging {
        events("passed", "failed", "skipped")
    }
}
