plugins {
    kotlin("jvm")
}

dependencies {
    // 严格保持纯 JVM / 跨平台无界面依赖，严禁引入 Compose / Skia / AWT / Swing / JNA / Android SDK
    api("com.squareup.okhttp3:okhttp:4.12.0")
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.1")
    api("org.json:json:20240303")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
}
