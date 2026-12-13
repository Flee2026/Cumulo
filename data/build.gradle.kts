// T00：数据层 —— android-library + androidx.sqlite，手写 SQL DAO（DBDD 决策 2：不用 ORM）。
// 迁移 SQL 的单一事实源在 ../../data/src/main/assets/db/migrations，本模块不得内联 DDL。
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "cumulo.data"
    compileSdk = 35

    defaultConfig {
        minSdk = 34
        // 迁移 SQL 单一事实源在 ../../data/src/main/assets/db/migrations，运行期由迁移 runner 执行（SCMP §4.2）
        // T00 只建骨架：runner 与 assets 打包随 T02/T32 落地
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
    implementation(project(":core-domain"))

    implementation(libs.androidx.core.ktx)
    // api 而非 implementation：`:data` 的公开签名里直接出现 `SupportSQLiteDatabase`
    // （`CumuloDatabase` 及其仓储构造参数），用 implementation 会让上游模块
    // 编译期看不到这个类。
    api(libs.androidx.sqlite)
    implementation(libs.androidx.sqlite.framework)
    // kotlinx-datetime 全仓零 import——
    // 时间类型一律用 `java.time`（minSdk 34，无需 desugaring）。

    testImplementation(libs.junit4)
}
