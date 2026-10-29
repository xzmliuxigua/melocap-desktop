"""西瓜录制 → 西瓜翻译 的字幕桥。

由桌面端 LiveRec 以子进程方式调用，把一条视频跑完
「解码 → VAD 切句 → SenseVoice 识别 → 逐句翻译 → 字幕时间轴」，
产出与视频同名的 ``.srt``；需要时再压一份烧字幕的 mp4。

为什么不直接调用翻译器的 GUI
------------------------------
它是 PyQt 程序，拉起来就要一个主窗口和一套事件循环。这里只需要那三个纯逻辑模块
（``video_pipeline`` / ``srt_formatter`` / ``video_burner``），它们不依赖 Qt。

产出为逐行 JSON
--------------
每行一个 JSON 对象，方便 Kotlin 侧边读边解析、实时展示进度，
不必等进程结束才能知道跑到哪一步。
"""

from __future__ import annotations

import argparse
import json
import sys
import time
import traceback
from pathlib import Path


def emit(kind: str, **payload) -> None:
    """向 stdout 写一行 JSON。必须立即 flush：调用方是逐行读的。"""
    payload["kind"] = kind
    sys.stdout.write(json.dumps(payload, ensure_ascii=False) + "\n")
    sys.stdout.flush()


def fail(message: str, detail: str = "") -> int:
    emit("error", message=message, detail=detail)
    return 1


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description="LiveRec 字幕翻译桥")
    parser.add_argument("--project", required=True, help="西瓜翻译项目根目录")
    parser.add_argument("--video", required=True, help="待处理的视频文件")
    parser.add_argument("--burn", action="store_true", help="额外压一份烧字幕的 mp4")
    parser.add_argument("--mode", default="both", choices=("both", "translation", "source"),
                        help="字幕语言模式：双语 / 仅译文 / 仅原文")
    parser.add_argument("--language", default="", help="强制指定源语言，空则用配置")
    args = parser.parse_args(argv)

    project_root = Path(args.project).resolve()
    if not (project_root / "tools" / "video_pipeline.py").is_file():
        return fail(f"不是有效的西瓜翻译目录：{project_root}")

    video = Path(args.video)
    if not video.is_file():
        return fail(f"视频不存在：{video}")

    # 必须先把项目根加进 sys.path，否则下面那些包导不进来。
    # 这一步不能放到顶部 import 里：那时 args 还没解析。
    sys.path.insert(0, str(project_root))

    try:
        from config import Config
        from speech.transcriber import Transcriber
        from tools.srt_formatter import SubtitleMode, format_cues
        from tools.video_pipeline import run_pipeline, srt_path_for
    except Exception as exc:  # noqa: BLE001
        return fail(f"加载西瓜翻译模块失败：{exc}", traceback.format_exc())

    cfg = Config.load()

    # 批处理路径必须用同步 transcribe()，而阿里百炼是流式回调式的。
    # 这里不改用户的全局配置，只本次调用选本地离线引擎。
    language = args.language or cfg.source_language or "auto"
    emit("stage", stage="loading", detail=f"加载识别引擎（语言 {language}）")

    try:
        transcriber = Transcriber(
            model_size=cfg.model_size,
            device=cfg.device,
            compute_type=cfg.compute_type,
            language=language,
        )
    except Exception as exc:  # noqa: BLE001
        return fail(f"识别引擎初始化失败：{exc}", traceback.format_exc())

    engine = getattr(transcriber, "_engine", "unknown")
    if engine != "sherpa_onnx":
        # 没装本地 ONNX 模型时会回退到 FunASR，那路还要 torch，启动很慢。
        emit("warn", message=f"识别引擎不是轻量 ONNX（实际 {engine}），首次运行会很慢")

    try:
        from translate.translator import Translator
        translator = Translator(
            api_key=cfg.api_key,
            base_url=cfg.custom_api_base_url if cfg.translation_backend == "custom"
            else "https://api.deepseek.com",
            source_language=cfg.source_language,
            target_language=cfg.target_language,
            model=cfg.model,
            backend=cfg.translation_backend,
            disable_thinking=cfg.disable_thinking,
            domain_style=cfg.domain_style,
        )
    except Exception as exc:  # noqa: BLE001
        return fail(f"翻译引擎初始化失败：{exc}", traceback.format_exc())

    mode_map = {
        "both": SubtitleMode.BOTH,
        "translation": SubtitleMode.TRANSLATION,
        "source": SubtitleMode.SOURCE,
    }
    mode = mode_map[args.mode]

    started = time.time()

    def on_progress(stage: str, frac: float) -> None:
        emit("progress", stage=stage, fraction=round(frac, 4))

    def on_segment(seg) -> None:
        emit(
            "segment",
            index=seg.index,
            startMs=seg.start_ms,
            endMs=seg.end_ms,
            source=seg.source,
            translation=seg.translation,
        )

    try:
        result = run_pipeline(
            str(video),
            transcriber,
            translate=lambda text: translator.translate_sync(text),
            on_progress=on_progress,
            on_segment=on_segment,
        )
    except Exception as exc:  # noqa: BLE001
        return fail(f"识别与翻译失败：{exc}", traceback.format_exc())
    finally:
        close = getattr(translator, "close", None)
        if callable(close):
            try:
                close()
            except Exception:  # noqa: BLE001
                pass

    # 落盘：与视频同名同目录，双击就能被播放器自动挂载。
    srt_path = srt_path_for(video)
    try:
        srt_path.write_text(format_cues(result.cues, mode), encoding="utf-8")
    except Exception as exc:  # noqa: BLE001
        return fail(f"字幕写入失败：{exc}", traceback.format_exc())

    emit(
        "srt",
        path=str(srt_path),
        cues=len(result.cues),
        durationMs=result.duration_ms,
        segments=result.segment_count,
        failedTranslations=result.failed_translations,
    )

    if args.burn:
        if not result.cues:
            emit("warn", message="没有字幕，跳过压制")
        else:
            emit("stage", stage="burning", detail="压制字幕到画面")
            try:
                from tools.video_burner import BurnStyle, burn_subtitles
                burned = video.with_name(video.stem + ".翻译.mp4")
                style = BurnStyle(
                    font_family=cfg.burn_font_family,
                    font_size=cfg.burn_font_size,
                    sub_color=cfg.burn_sub_color,
                    src_color=cfg.burn_src_color,
                    position=cfg.burn_position,
                    bg_enabled=cfg.burn_bg_enabled,
                    bg_opacity=cfg.burn_bg_opacity,
                    margin_v=cfg.burn_margin_v,
                )
                burn_subtitles(
                    str(video), str(burned), result.cues, mode=mode, style=style,
                    on_progress=lambda f: emit("progress", stage="burning", fraction=round(f, 4)),
                )
                emit("burned", path=str(burned))
            except Exception as exc:  # noqa: BLE001
                # 压制失败不应抹掉已经成功的 .srt
                emit("warn", message=f"压制失败：{exc}")

    emit("done", elapsedSec=round(time.time() - started, 2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
