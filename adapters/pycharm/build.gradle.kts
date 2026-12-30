plugins {
    java
    id("org.jetbrains.intellij.platform") version "2.20.1"
}

group = "local.autoclaw"
version = "1.0.0"

repositories {
    mavenCentral()
    // 本项目零外部依赖；仅需 IntelliJ Platform Gradle Plugin 的仓库集。
    // 其中 localPlatformArtifacts() 注册的本地 Ivy 仓库负责解析 localIde:<产品>:<版本>，
    // 不声明它时解析会回落到全局 init.gradle 的远程镜像并 404。
    intellijPlatform {
        defaultRepositories()
    }
}

dependencies {
    // 单一事实来源：平台无关逻辑全部在 :core
    implementation(project(":core"))

    intellijPlatform {
        // 以本机安装的 PyCharm 2026.3 为编译/打包基准，不在线下载 IDE。
        // 用无空格 junction 指向真实安装目录（带空格路径会让 localIvy 仓库解析异常）
        local("D:/programs/PyCharm2026.3")
        // 2026.3 起 VCS 核心 API（AbstractVcs / ChangeProvider 等）拆进了捆绑插件 com.intellij.platform.vcs
        bundledPlugin("com.intellij.platform.vcs")
        // Markdown 捆绑插件：注册 psi.referenceContributor / gotoDeclarationHandler / inspectionSuppressor
        bundledPlugin("org.intellij.plugins.markdown")
        // Python PSI：给 Python docstring/字符串里的 toc 链接注册子范围引用（Ctrl 悬停只高亮链接）
        bundledPlugin("PythonCore")
    }
    // 2.20.1 对 2026.3 新布局的缺口：local() 的平台 classpath 剔除了 lib 下四个 intellij.platform.vcs.*.jar，
    // 而 bundledPlugin 描述符只涵盖插件自己的 lib/modules，不含这四个（VcsException/Change/ContentRevision 所在）。
    // 显式补进编译类路径（compileOnly 不入产物，运行期由平台类加载器解析）。
    compileOnly(files(
        "D:/programs/PyCharm2026.3/lib/intellij.platform.vcs.core.jar",
        "D:/programs/PyCharm2026.3/lib/intellij.platform.vcs.shared.jar",
        "D:/programs/PyCharm2026.3/lib/intellij.platform.vcs.impl.shared.jar",
        "D:/programs/PyCharm2026.3/lib/intellij.platform.vcs.dvcs.impl.shared.jar",
        // git diff 预览虚拟文件的底层 ChangeDiffRequestProducer
        "D:/programs/PyCharm2026.3/plugins/platform-vcs-plugin/lib/modules/intellij.platform.vcs.impl.jar",
    ))
}

// 2026.3 平台类是 Java 25 字节码（class 69）：编译/运行必须用 JDK 25。
// 本机 JAVA_HOME 已是 JDK 25（mise），无需额外 toolchain 下载。
java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

// 仓库根 presets/pycharm 作为插件资源打进 jar（/presets/pycharm/...），供设置页「应用全局预设」按钮读取
tasks.processResources {
    from(rootProject.file("presets/pycharm")) {
        into("presets/pycharm")
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(25)
}

// 产物名保持 my-pycharm-<version>.zip（与历史发行/updatePlugins.xml 对齐）
tasks.named<Zip>("buildPlugin") {
    archiveBaseName.set("my-pycharm")
}

val toolchainService = extensions.getByType<JavaToolchainService>()

tasks {
    register<JavaExec>("selfTest") {
        group = "verification"
        description = "运行适配层 + core 的冒烟测试（对齐 adapters/vscode 的 test/smoke.mjs）"
        mainClass.set("local.autoclaw.mypycharm.PureSelfTest")
        classpath = sourceSets["main"].runtimeClasspath
        workingDir = rootProject.projectDir
        javaLauncher = toolchainService.launcherFor {
            languageVersion = JavaLanguageVersion.of(25)
        }
    }
}
