package com.liverec.desktop.core

/**
 * 版本号的**唯一来源**。
 *
 * 之前它在五个地方各写一遍（侧边栏、设置页两处、启动日志、更新检查的
 * `currentVersionCode`），改版本时漏一处就会出现「设置里显示 1.1、但更新检查还在拿 1 去比」
 * 这种查不出来的错。
 *
 * [CODE] 是与云端 `version.json` 比较的整数，[NAME] 是给人看的版本号。
 * 升版本时**两个都改**：只改 NAME 的话更新检查会永远说「已是最新」。
 *
 * 注意：`app/build.gradle.kts` 的 `packageVersion` 是 Gradle 层面的字面量，读不到这里的 Kotlin 常量，
 * 改版本时要一并改掉。
 */
object AppVersion {
    const val NAME = "1.0.0"
    const val CODE = 1

    val display: String get() = "v$NAME"
}
