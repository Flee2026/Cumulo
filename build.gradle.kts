// T00：根工程只声明插件，不在根工程应用（避免不必要配置）。
// 版本全部来自 gradle/libs.versions.toml（单一版本事实源，NFR-MAINT-04）。
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
}

tasks.register<Delete>("clean") {
    delete(rootProject.layout.buildDirectory)
}
