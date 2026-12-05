package com.localcodeagent.inference

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

fun interface TokenCallback {
    fun onToken(token: String)
}

interface InferenceEngine {
    val isModelLoaded: Boolean
    val loadedModelPath: String?
    suspend fun loadModel(path: String, config: ModelConfig): Result<Unit>
    suspend fun unloadModel()
    fun generateStream(
        prompt: String,
        maxTokens: Int = 512,
        temperature: Float = 0.2f,
        topP: Float = 0.9f,
        stopSequences: List<String> = emptyList()
    ): Flow<String>
    fun cancelGeneration()
    fun isGpuSupported(): Boolean
}

class LlamaBridge : InferenceEngine {

    private val mutex = Mutex()
    @Volatile
    private var nativeHandle: Long = 0L

    @Volatile
    private var currentPath: String? = null

    override val isModelLoaded: Boolean
        get() = nativeHandle != 0L

    override val loadedModelPath: String?
        get() = currentPath

    override suspend fun loadModel(path: String, config: ModelConfig): Result<Unit> =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                if (nativeHandle != 0L && currentPath == path) {
                    // Avoid duplicate model loading
                    return@withContext Result.success(Unit)
                }
                if (nativeHandle != 0L) {
                    nativeUnloadModel(nativeHandle)
                    nativeHandle = 0L
                    currentPath = null
                }
                if (!ensureNativeLoaded()) {
                    return@withContext Result.failure(
                        UnsatisfiedLinkError("libllama_jni.so could not be loaded on this device")
                    )
                }
                val handle = nativeLoadModel(
                    modelPath = path,
                    nCtx = config.contextSize,
                    nThreads = config.threads,
                    nGpuLayers = if (config.useGpu && nativeIsGpuSupported()) config.gpuLayers else 0,
                    useMmap = config.useMmap
                )
                if (handle == 0L) {
                    Result.failure(IllegalStateException("Failed to load GGUF model at $path"))
                } else {
                    nativeHandle = handle
                    currentPath = path
                    Result.success(Unit)
                }
            }
        }

    override suspend fun unloadModel() = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (nativeHandle != 0L) {
                nativeUnloadModel(nativeHandle)
                nativeHandle = 0L
                currentPath = null
            }
        }
    }

    override fun generateStream(
        prompt: String,
        maxTokens: Int,
        temperature: Float,
        topP: Float,
        stopSequences: List<String>
    ): Flow<String> = callbackFlow {
        val handle = nativeHandle
        if (handle == 0L) {
            close(IllegalStateException("No model loaded"))
            return@callbackFlow
        }

        val callback = TokenCallback { token ->
            trySend(token)
        }

        val code = nativeGenerateStream(
            handle = handle,
            prompt = prompt,
            maxTokens = maxTokens,
            temperature = temperature,
            topP = topP,
            stopSequences = stopSequences.toTypedArray(),
            callback = callback
        )

        if (code < 0) {
            close(IllegalStateException("llama.cpp generation error code=$code"))
        } else {
            close()
        }

        awaitClose {
            nativeCancelGeneration()
        }
    }.flowOn(Dispatchers.IO)

    override fun cancelGeneration() {
        if (nativeLibLoaded) {
            nativeCancelGeneration()
        }
    }

    override fun isGpuSupported(): Boolean {
        return nativeLibLoaded && nativeIsGpuSupported()
    }

    private external fun nativeLoadModel(
        modelPath: String,
        nCtx: Int,
        nThreads: Int,
        nGpuLayers: Int,
        useMmap: Boolean
    ): Long

    private external fun nativeUnloadModel(handle: Long)
    private external fun nativeCancelGeneration()
    private external fun nativeGenerateStream(
        handle: Long,
        prompt: String,
        maxTokens: Int,
        temperature: Float,
        topP: Float,
        stopSequences: Array<String>,
        callback: TokenCallback
    ): Int

    private external fun nativeIsGpuSupported(): Boolean

    companion object {
        @Volatile
        private var nativeLibLoaded = false

        @Synchronized
        fun ensureNativeLoaded(): Boolean {
            if (nativeLibLoaded) return true
            return try {
                System.loadLibrary("llama_jni")
                nativeLibLoaded = true
                true
            } catch (_: Throwable) {
                nativeLibLoaded = false
                false
            }
        }
    }
}
