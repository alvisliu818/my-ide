plugins {
    kotlin("multiplatform") version "2.5.0"
}

group = "local.autoclaw"
version = "1.0.0"

repositories {
    mavenCentral()
}

kotlin {
    compilerOptions {
        // @JsExport 在 Kotlin 2.5 仍是实验特性；显式 opt-in 避免满屏警告
        optIn.add("kotlin.js.ExperimentalJsExport")
    }

    // PyCharm 适配层（Java）直接依赖 JVM 产物
    jvm()

    // VS Code 适配层通过 esbuild 打包这里的 CommonJS 产物
    js {
        nodejs()
        binaries.library()
        useCommonJs()
    }
}
