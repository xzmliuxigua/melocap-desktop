package com.liverec.desktop.analysis

import java.io.File

typealias SubtitleCue = com.liverec.desktop.translate.SubtitleCue
fun parseHighlightSrt(text: String): List<SubtitleCue> = com.liverec.desktop.translate.parseSrt(text).map { it.copy(source = it.source.replace('\n', ' ')) }
fun loadHighlightSubtitles(dir: File, video: File?): List<SubtitleCue> = com.liverec.desktop.translate.loadCuesFor(video,dir)
