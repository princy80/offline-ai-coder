# LocalCodeAgent — Ultra-Lightweight Offline AI Coding Agent for Android

A standalone, 100% offline Android coding assistant powered by **Kotlin**, **Jetpack Compose**, **SQLite**, and **llama.cpp** (GGUF 1B–3B Q4 models).

## Architecture

- **`app/src/main/cpp/`**: `CMakeLists.txt` + `llama_jni.cpp` JNI bridge to `llama.cpp` with `mmap` loading, streaming token callback, instant cancellation, KV-cache clearing, and optional Vulkan GPU offload (`-DENABLE_VULKAN=ON`).
- **`inference/`**:
  - `LlamaBridge.kt`: Thread-safe JNI wrapper preventing duplicate model loads and releasing native memory on demand.
  - `ModelManager.kt`: Stores GGUF models separately in app-external storage (`models/`), supports SAF `.gguf` import, optional on-demand download of 1B–3B Q4 models, cache cleanup, and model deletion.
  - `PerformanceMonitor.kt`: Monitors free RAM and `PowerManager` thermal status, dynamically adapting thread count and context window.
- **`storage/`**:
  - `LocalDatabase.kt`: Lightweight `SQLiteOpenHelper` for conversations, messages, authorized projects, and pre-edit file snapshots (undo/rollback).
  - `WorkspaceFileManager.kt`: Scoped file access with path-traversal protection, compact project indexing, line-ranged reads, and snapshot-backed edits.
- **`agent/`**:
  - `AgentEngine.kt`: Tool-calling loop (`User -> Plan -> Tool -> Result -> Next -> Complete`) with context budgeting and destructive-command approval gates.
  - `ErrorAnalyzer.kt`: Parses compiler/runtime errors from terminal output for one-tap AI debugging.
- **`terminal/`**:
  - `TerminalExecutor.kt`: Sandboxed `/system/bin/sh` execution with streaming output and destructive command detection.
  - `GitManager.kt`: Native `git` CLI integration (when available) with read-only `.git` fallback.
- **`ui/`**: Minimal dark-theme Jetpack Compose interface with **Chat**, **Projects**, **Editor**, **Terminal**, and **Models** tabs.

## Building

1. Open this folder in **Android Studio** (AGP 8.7+, NDK r26+, CMake 3.22.1+).
2. (Optional) To build completely offline without CMake fetching `llama.cpp`, clone `https://github.com/ggerganov/llama.cpp` into `app/src/main/cpp/third_party/llama.cpp`.
3. Sync Gradle and build/run on an `arm64-v8a` Android device (Android 8.0+ / API 26+).
4. In the **Models** tab, import any 1B–3B Q4 `.gguf` model (or download one on demand) and start coding offline.
