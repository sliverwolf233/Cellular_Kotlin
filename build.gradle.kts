// 项目级构建脚本：仅声明插件版本，业务逻辑全部在 app module
plugins {
    // AGP 8.3.x：要求 Gradle 8.4+ / JDK 17（与 CI 中 setup-gradle@v3 提供的 8.7 匹配）
    id("com.android.application") version "8.3.2" apply false

    // Kotlin 1.9.24 与 Compose Compiler 1.5.14 严格配对
    // （见 app/build.gradle.kts 中 kotlinCompilerExtensionVersion）
    id("org.jetbrains.kotlin.android") version "1.9.24" apply false
}
