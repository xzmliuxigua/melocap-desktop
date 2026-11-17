"""Local translation-app adapter. No GUI, no writes to translation-app config."""
import argparse
import contextlib
import json
import re
import subprocess
import sys
import tempfile
from pathlib import Path


def emit(kind, **fields):
    print(json.dumps(dict(kind=kind, **fields), ensure_ascii=False), flush=True)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--project', required=True)
    parser.add_argument('--video', required=True)
    parser.add_argument('--language', default='auto')
    parser.add_argument('--translate', action='store_true')
    parser.add_argument('--allow-network', action='store_true')
    args = parser.parse_args()
    for stream in (sys.stdout, sys.stderr):
        stream.reconfigure(encoding='utf-8', errors='replace')
    root = Path(args.project).resolve()
    sys.path.insert(0, str(root))
    import numpy as np
    from config import Config
    from audio.vad import VoiceDetector
    from tools.video_pipeline import find_ffmpeg, probe_duration_ms
    from tools.srt_formatter import Cue
    from tools.subtitle_cue_builder import build as build_cues
    import sherpa_onnx

    cfg = Config.load()
    language = args.language or cfg.source_language or 'auto'
    # Explicit local-only recognizer: never follows a cloud ASR setting or downloads a model.
    model = root / 'models/sensevoice_onnx/model.int8.onnx'
    tokens = root / 'models/sensevoice_onnx/tokens.txt'
    if not model.is_file() or not tokens.is_file():
        raise RuntimeError('本地 SenseVoice 模型或 tokens.txt 缺失')
    emit('progress', stage='加载本地模型', fraction=0)
    with contextlib.redirect_stdout(sys.stderr):
        recognizer = sherpa_onnx.OfflineRecognizer.from_sense_voice(
            model=str(model), tokens=str(tokens), language=language,
            use_itn=True, num_threads=2)
    translator = None
    if args.translate:
        backend = cfg.translation_backend
        if backend not in ('local_nmt', 'none') and not args.allow_network:
            raise RuntimeError('翻译软件当前使用联网翻译；请改用本地模型或明确开启允许联网翻译')
        with contextlib.redirect_stdout(sys.stderr):
            from translate.translator import Translator
            custom = backend == 'custom'
            translator = Translator(
                api_key=cfg.custom_api_key if custom else cfg.api_key,
                base_url=cfg.custom_api_base_url if custom else 'https://api.deepseek.com',
                model=cfg.custom_model if custom else cfg.model,
                source_language=language, target_language=cfg.target_language,
                backend=backend, disable_thinking=cfg.disable_thinking,
                domain_style=cfg.domain_style, local_nmt_model=cfg.local_nmt_model)

    ffmpeg = find_ffmpeg()
    duration = probe_duration_ms(ffmpeg, args.video)
    vad = VoiceDetector(sample_rate=16000, silence_threshold_ms=400,
                        min_speech_sec=0.3, max_speech_sec=8.0, threshold=0.3)
    # Force the installed ONNX VAD; no fallback which might download weights.
    with contextlib.redirect_stdout(sys.stderr):
        from audio.vad import SileroVadOnnx
        vad._model = SileroVadOnnx(str(root / 'models/silero_vad.onnx'))
        vad._is_onnx = True
    raw = []
    speech_count = 0
    failed_translation = 0

    def handle(chunks, spans):
        nonlocal speech_count, failed_translation
        for audio, (s, e) in zip(chunks, spans):
            if len(audio) < 4800:
                continue
            if float(np.sqrt(np.mean(audio.astype(np.float64)**2))) < 0.005:
                continue
            speech_count += 1
            # Decode directly: translation-app transcribe() swallows failures as empty text.
            peak = float(np.max(np.abs(audio)))
            normalized = audio.astype(np.float32) * (0.95 / peak if peak > 0.001 else 1.0)
            stream = recognizer.create_stream()
            stream.accept_waveform(16000, normalized)
            recognizer.decode_stream(stream)
            text = re.sub(r'<\|[^|]*\|>', '', stream.result.text or '').strip()
            if not text:
                continue
            translated = ''
            if translator:
                try:
                    with contextlib.redirect_stdout(sys.stderr):
                        translated = (translator.translate_sync(text) or '').strip()
                    if not translated:
                        failed_translation += 1
                except Exception:
                    failed_translation += 1
            raw.append(Cue(start_ms=s*1000//16000, end_ms=e*1000//16000,
                           source=text, translation=translated))

    decoded = 0
    # stderr goes to disk while stdout is drained. Check FFmpeg exit status before publishing cues.
    with tempfile.TemporaryFile() as errors:
        proc = subprocess.Popen([ffmpeg, '-nostdin', '-v', 'error', '-i', args.video,
                                 '-vn', '-ac', '1', '-ar', '16000', '-f', 'f32le', '-'],
                                stdout=subprocess.PIPE, stderr=errors)
        try:
            while True:
                data = proc.stdout.read(64000)
                if not data:
                    break
                if len(data) % 4:
                    raise RuntimeError('音频解码返回不完整采样')
                audio = np.frombuffer(data, dtype=np.float32).copy()
                decoded += len(audio)
                with contextlib.redirect_stdout(sys.stderr):
                    chunks = vad.process(audio)
                handle(chunks, vad.take_segment_spans())
                emit('progress', stage='识别与翻译' if translator else '识别中',
                     fraction=min(0.98, decoded / 16 / duration) if duration > 0 else 0)
            if proc.wait() != 0:
                raise RuntimeError('FFmpeg 音频解码失败，请检查视频是否有可用音轨')
        finally:
            proc.stdout.close()
            if proc.poll() is None:
                proc.kill()
                proc.wait()
    if decoded == 0:
        raise RuntimeError('视频没有可用音频采样')
    with contextlib.redirect_stdout(sys.stderr):
        chunks = vad.flush()
    handle(chunks, vad.take_segment_spans())
    cues = build_cues(raw, duration or decoded*1000//16000)
    if speech_count > 0 and not cues:
        raise RuntimeError('检测到语音但未识别出有效字幕，请检查语言或模型')
    if failed_translation:
        emit('warn', message=f'{failed_translation} 句翻译失败，已保留原文')
    for cue in cues:
        emit('cue', s=cue.start_ms, e=cue.end_ms, x=cue.source, y=cue.translation)
    if not cues:
        emit('warn', message='未检测到有效语音')
    emit('done', count=len(cues))


if __name__ == '__main__':
    try:
        main()
    except Exception as exc:
        emit('error', message=str(exc))
        sys.exit(1)
