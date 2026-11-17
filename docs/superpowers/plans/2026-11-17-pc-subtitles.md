# PC Subtitles Implementation Plan

> **For agentic workers:** Use superpowers:executing-plans inline. User requested completion without further procedural confirmation. No commits or pushes authorized.

**Goal:** Connect E:/翻译 to PC subtitle generation, recording automation, playback, editing and export.
**Architecture:** One shared cue/store/timeline contract; cancellable Python bridge; serialized session worker with per-target exclusion; shared overlay and mapped export cues.
**Tech Stack:** Kotlin, Compose, coroutines, Python subprocess, FFmpeg, existing translator.
**Spec:** docs/superpowers/specs/2026-11-17-pc-subtitle-pipeline-design.md

## Global Constraints
- Preserve current changes, icon, typography; no physical mouse.
- No cloud requests in verification, no user media; no overwrite of running JAR.
- No commits/pushes. Work in existing feature workspace with all dependent uncommitted changes.

## Review Focus
- Missing segment shifts evidence: test explicit media offset ranges.
- Same target auto/manual races: serialize per-target and worker, test duplicate rejection.
- Late completion after stop: worker publishes SRT on every update, no global pending wait.
- Cancellation: kill process tree, retain prior good artifacts, test with sleeping stub.
- Subtitle text escaping/Unicode: real FFmpeg synthetic burn and soft track probes.

### Task 1: Cue/store/time contract
Files: translate/SubtitleCues.kt, analysis/SubtitleCue.kt, translate/SubtitleCuesTest.kt.
Interfaces: SubtitleCue(startMillis,endMillis,source,translation=""), parseSrt, formatSrt, loadCuesFor, sliceCues, remapCues, SubtitleStore.
- [ ] Write tests: multiline/BOM/dot/invalid SRT, broken JSONL fallback, two segment appends retained, range split/repeat/gaps.
- [ ] RED: run :app:test --tests '*SubtitleCuesTest'.
- [ ] Implement atomic serialized store, tolerant validated parser and clipping.
- [ ] GREEN: same command.

### Task 2: Bridge and task service
Files: translate/SubtitleBridge.kt, resources/subtitle_bridge.py, translate/SubtitleService.kt; data Models/ConfigCodec; tests translate/SubtitleBridgeTest.kt.
Interfaces: SubtitleOptions; bridge suspend recognize(video,options,onProgress); SubtitleService.submit(target,files,options), jobs StateFlow; onSegmentClosed(session,file,start,options), finishSession.
- [ ] Test Python stub successful cue parse, no valid output failure, cancellation process termination, serialized/duplicate target jobs and old data survival.
- [ ] RED: targeted tests; implement minimum; GREEN.
- [ ] Bridge uses local engine unless explicit translate enabled, temp output/progress, UTF8, configurable paths. No translator secrets read by Kotlin.

### Task 3: Recording/config/UI
Files: RecordingController, Models/ConfigCodec, SettingsScreen, LibraryScreen, components/SubtitleDialog.kt.
- [ ] Config roundtrip/old defaults tests RED→GREEN.
- [ ] Add automatic subtitle toggle, paths/language/translate; explicit generate/import/cancel dialog with dependency report and progress.
- [ ] Hook actual closed recorder segment callback with media start offset. Serialize manual and automatic per-session writes. Finish without blocking video or global waits.

### Task 4: Playback/edit/export
Files: components/SubtitleOverlay.kt, PlayerScreen, ClipEditorScreen, PreviewPanel, editing/FilmExporter and new TimelineSubtitles; quick cut path.
Interfaces: export cue projection based on actual ExportSlice file offsets; output SRT plus optional mov_text or burn mode.
- [ ] Timeline repeat/split/still/missing-part tests RED→GREEN.
- [ ] Shared overlay for video and editor, independent subtitle toggle, refresh after generate/import.
- [ ] Export options none/soft/burn, use same mapped cues and configurable font/position. Temporary files cleanup and no stale data.
- [ ] Quick clips preserve mapped SRT alongside archived output.

### Task 5: Verification
- [ ] Full :app:test, count XML reports.
- [ ] Synthetic video + local TTS sample via translator local only, inspect valid cues; FFmpeg burn/soft probe.
- [ ] Isolated UI render, alternate package output, JAR testzip, git diff --check.
- [ ] Independent review and resolve important findings with tests. Report unverified live quality and long recordings honestly.
