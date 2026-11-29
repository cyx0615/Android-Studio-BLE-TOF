pluginManagement {
    repositories {
        maven { url = uri("https://mirrors.cloud.tencent.com/maven") }
        google()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven { url = uri("https://mirrors.cloud.tencent.com/maven") }
        google()
    }
}
rootProject.name = "MyApplication"
include(":app")
