package com.liverec.desktop.core

/**
 * 作者信息。全仓库唯一一份，与手机版（E:\AI\record）保持 100% 一致。
 *
 * ## 为什么单独一个文件
 *
 * 作者信息会出现在「关于」页、分享日志落款、以及未来可能的导出信息中，
 * 不能散写在界面代码里 —— 否则改动时容易漏掉某处。
 *
 * ## 为什么是常量
 *
 * 它们是作者的身份标识，不是用户配置项。
 */
object Author {

    /** 显示名。用于署名行。 */
    const val NAME = "刘西瓜皮皮"

    /**
     * B站 主页。
     *
     * 已去除分享带出的跟踪参数 `?spm_id_from=...`。
     */
    const val BILIBILI_HOME = "https://space.bilibili.com/1366321010"
}
