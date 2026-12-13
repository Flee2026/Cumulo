// T00：构建骨架。模块集合的单一事实源（SDD §5.10）。
// :app → :data → :core-domain；:core-domain 为纯 JVM，无 Android 依赖。
pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    // 禁止模块各自声明仓库，版本与来源只来自 gradle/libs.versions.toml
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "Cumulo"

include(":core-domain")
include(":data")
include(":app")
