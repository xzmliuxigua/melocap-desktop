import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.testing.Test
import org.gradle.process.CommandLineArgumentProvider
import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
}

dependencies {
    implementation(project(":core-headless"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)

    // Networking & async
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.8.1")

    // JSON
    implementation("org.json:json:20240303")

    // 防休眠：SetThreadExecutionState 只在 Win32 上有，JNA 是调它最轻的路子
    implementation("net.java.dev.jna:jna-platform:5.6.0")

    // Testing
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
}

compose.desktop {
    application {
        mainClass = "com.liverec.desktop.MainKt"
        jvmArgs += listOf(
            "-Dfile.encoding=UTF-8",
            "-XX:+IgnoreUnrecognizedVMOptions",
            "-XX:+UseZGC",
            "-XX:+ZGenerational",
            "-Xms64m",
            "-Xmx768m",
            "-XX:SoftMaxHeapSize=256m",
            "-XX:ZUncommitDelay=15",
            "-XX:MaxDirectMemorySize=1024m",
        )

        nativeDistributions {
            targetFormats(TargetFormat.Exe)
            packageName = "MeloCap"
            packageVersion = "2.0"
            description = "西瓜录制 MeloCap - 跨平台直播录制、弹幕管理与智能剪辑桌面端"
            vendor = "MeloCap"

            modules(
                "java.desktop",
                "java.instrument",
                "java.logging",
                "java.management",
                "java.naming",
                "java.net.http",
                "java.sql",
                "java.xml",
                "jdk.charsets",
                "jdk.crypto.ec",
                "jdk.crypto.mscapi",
                "jdk.localedata",
                "jdk.unsupported",
                "jdk.zipfs",
            )

            windows {
                // Compose Desktop 1.7.0 WindowsVersionChecker 要求 Exe 目标为三段 MAJOR.MINOR.BUILD；主版本号与安装包名仍为 2.0
                exePackageVersion = "2.0.0"
                menuGroup = "MeloCap"
                iconFile.set(rootProject.file("packaging/melocap.ico"))
                dirChooser = true
                perUserInstall = true
                shortcut = true
                menu = true
                upgradeUuid = "A8F3D2C1-6B4E-4C9A-9E12-7F5D3A8C1B4E"
            }
        }
    }
}

tasks.named<Test>("test") {
    dependsOn(":daemon-headless:daemonFatJar")
    val daemonJar = project(":daemon-headless").layout.buildDirectory.file("dist/melocap-daemon.jar")
    inputs.file(daemonJar)
        .withPropertyName("daemonFatJar")
        .withPathSensitivity(PathSensitivity.NONE)
    jvmArgumentProviders.add(
        CommandLineArgumentProvider {
            listOf("-Dmelocap.daemonJar=${daemonJar.get().asFile.absolutePath}")
        },
    )
}
