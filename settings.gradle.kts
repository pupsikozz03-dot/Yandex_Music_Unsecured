pluginManagement {
    repositories {
        // Зеркало google()/mavenCentral()/gradlePluginPortal() (dl.google.com недоступен)
        maven("https://mirrors.cloud.tencent.com/nexus/repository/maven-public/")
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        maven("https://mirrors.cloud.tencent.com/nexus/repository/maven-public/")
        mavenCentral()
    }
}
rootProject.name = "YM_UNS_ANDR"
include(":app")
