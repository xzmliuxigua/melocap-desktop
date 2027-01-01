import org.gradle.jvm.tasks.Jar

plugins {
    kotlin("jvm")
    application
}

application {
    mainClass.set("com.liverec.daemon.DaemonMainKt")
}

dependencies {
    implementation(project(":core-headless"))
    // 仅引入轻量 JNA 核心（无 jna-platform），用于 Windows 挂机录制防休眠 SetThreadExecutionState
    implementation("net.java.dev.jna:jna:5.6.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
}

val daemonFatJar = tasks.register<Jar>("daemonFatJar") {
    group = "distribution"
    description = "打包无界面轻后台独立瘦身 JAR (melocap-daemon.jar)"
    archiveFileName.set("melocap-daemon.jar")
    destinationDirectory.set(layout.buildDirectory.dir("dist"))
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE

    manifest {
        attributes["Main-Class"] = "com.liverec.daemon.DaemonMainKt"
    }

    from(sourceSets.main.get().output)
    from(rootProject.file("packaging/melocap.ico")) {
        into("")
    }
    dependsOn(configurations.runtimeClasspath)
    from({
        configurations.runtimeClasspath.get()
            .filter { it.name.endsWith(".jar") }
            .map { zipTree(it) }
    })

    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA")
    exclude("META-INF/INDEX.LIST", "META-INF/DEPENDENCIES")
}

val buildDaemonRuntime = tasks.register("buildDaemonRuntime") {
    group = "distribution"
    description = "使用 jlink 裁剪轻后台极简 JRE 运行时（保留 java.exe / javaw.exe，绝不含 java.desktop）"
    dependsOn(daemonFatJar)

    val outputDirProvider = layout.buildDirectory.dir("daemon-runtime")
    val jarFileProvider = daemonFatJar.flatMap { it.archiveFile }
    outputs.dir(outputDirProvider)
    inputs.file(jarFileProvider)

    doLast {
        val javaHome = System.getenv("JAVA_HOME")?.takeIf { it.isNotBlank() }
            ?: System.getProperty("java.home")
        val jlinkExe = File(javaHome, if (System.getProperty("os.name").startsWith("Windows", true)) "bin/jlink.exe" else "bin/jlink")
        val jdepsExe = File(javaHome, if (System.getProperty("os.name").startsWith("Windows", true)) "bin/jdeps.exe" else "bin/jdeps")
        require(jlinkExe.isFile) { "找不到 jlink：$jlinkExe，请设置 JAVA_HOME 指向完整 JDK 21" }

        val jarFile = jarFileProvider.get().asFile
        val outputDir = outputDirProvider.get().asFile
        if (outputDir.exists()) {
            outputDir.deleteRecursively()
        }

        // 先用 jdeps 校核基础依赖模块（绝不包含 java.desktop）
        val detectedModules = if (jdepsExe.isFile) {
            val proc = ProcessBuilder(
                jdepsExe.absolutePath,
                "--ignore-missing-deps",
                "--print-module-deps",
                "--multi-release", "21",
                jarFile.absolutePath,
            ).redirectErrorStream(false).start()
            val out = proc.inputStream.bufferedReader(Charsets.UTF_8).readText().trim()
            proc.errorStream.bufferedReader(Charsets.UTF_8).readText()
            proc.waitFor()
            if (proc.exitValue() == 0 && out.isNotBlank()) {
                out.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
            } else emptySet()
        } else emptySet()

        val requiredModules = linkedSetOf(
            "java.base",
            "java.logging",
            "jdk.charsets",
            "jdk.crypto.ec",
            "jdk.crypto.mscapi",
        )
        requiredModules.addAll(detectedModules.filterNot { it == "java.desktop" })
        // 若 jdeps 检测到 java.desktop 仅因 JNA/可选引用，显式告警但不强行带入桌面图形栈
        if ("java.desktop" in detectedModules) {
            logger.lifecycle("[daemon-runtime] jdeps 提示可选依赖 java.desktop，已按无界面极简原则剔除。")
        }
        val modulesCsv = requiredModules.joinToString(",")
        logger.lifecycle("[daemon-runtime] jlink 模块列表：$modulesCsv")

        val jlinkProc = ProcessBuilder(
            jlinkExe.absolutePath,
            "--add-modules", modulesCsv,
            "--strip-debug",
            "--no-header-files",
            "--no-man-pages",
            // 注意：绝不能加 --strip-native-commands，否则会删掉启动后台所需的 java.exe / javaw.exe
            "--output", outputDir.absolutePath,
        ).inheritIO().start()
        val code = jlinkProc.waitFor()
        check(code == 0) { "jlink 执行失败，退出码=$code" }
    }
}
