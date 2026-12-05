package com.localcodeagent.inference

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

sealed class DownloadState {
    data class Progress(val bytesRead: Long, val totalBytes: Long) : DownloadState()
    data class Completed(val model: LocalModelInfo) : DownloadState()
    data class Error(val message: String) : DownloadState()
}

class ModelManager(
    private val context: Context,
    private val engine: InferenceEngine,
    private val performanceMonitor: PerformanceMonitor
) {
    private val modelsDir: File
        get() {
            val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, "models")
            if (!dir.exists()) dir.mkdirs()
            return dir
        }

    fun listInstalledModels(): List<LocalModelInfo> {
        return modelsDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".gguf", ignoreCase = true) }
            ?.sortedBy { it.name }
            ?.map { file ->
                LocalModelInfo(
                    name = file.name,
                    path = file.absolutePath,
                    sizeBytes = file.length(),
                    quantization = inferQuantization(file.name),
                    estimatedParams = inferParams(file.name)
                )
            }
            ?: emptyList()
    }

    suspend fun importModelFromUri(uri: Uri): Result<LocalModelInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val fileName = resolveFileName(uri) ?: "imported_model_${System.currentTimeMillis()}.gguf"
            require(fileName.endsWith(".gguf", ignoreCase = true)) {
                "Only .gguf model files are supported"
            }
            val destFile = File(modelsDir, fileName)
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(destFile).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                    }
                }
            } ?: error("Unable to open selected file")

            LocalModelInfo(
                name = destFile.name,
                path = destFile.absolutePath,
                sizeBytes = destFile.length(),
                quantization = inferQuantization(destFile.name),
                estimatedParams = inferParams(destFile.name)
            )
        }
    }

    fun downloadModel(model: RecommendedModel): Flow<DownloadState> = flow {
        val tempFile = File(context.cacheDir, "${model.fileName}.part")
        val targetFile = File(modelsDir, model.fileName)
        var connection: HttpURLConnection? = null
        try {
            val url = URL(model.downloadUrl)
            connection = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
            }
            val responseCode = connection.responseCode
            if (responseCode !in 200..299) {
                emit(DownloadState.Error("HTTP $responseCode while downloading ${model.fileName}"))
                return@flow
            }
            val totalBytes = connection.contentLengthLong
            var downloaded = 0L

            connection.inputStream.use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        emit(DownloadState.Progress(downloaded, totalBytes))
                    }
                }
            }

            if (targetFile.exists()) targetFile.delete()
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }

            emit(
                DownloadState.Completed(
                    LocalModelInfo(
                        name = targetFile.name,
                        path = targetFile.absolutePath,
                        sizeBytes = targetFile.length(),
                        quantization = model.quantization,
                        estimatedParams = model.params
                    )
                )
            )
        } catch (t: Throwable) {
            tempFile.delete()
            emit(DownloadState.Error(t.message ?: "Download failed"))
        } finally {
            connection?.disconnect()
        }
    }.flowOn(Dispatchers.IO)

    suspend fun loadModelOnDemand(modelPath: String, requestedConfig: ModelConfig): Result<ModelConfig> {
        val adapted = performanceMonitor.adaptConfig(requestedConfig)
        val result = engine.loadModel(modelPath, adapted)
        return result.map { adapted }
    }

    suspend fun releaseModelMemory() {
        engine.unloadModel()
    }

    suspend fun deleteModel(path: String): Boolean = withContext(Dispatchers.IO) {
        if (engine.loadedModelPath == path) {
            engine.unloadModel()
        }
        File(path).delete()
    }

    suspend fun clearTemporaryCaches(): Long = withContext(Dispatchers.IO) {
        var freed = 0L
        context.cacheDir.listFiles()?.forEach { file ->
            freed += file.length()
            file.deleteRecursively()
        }
        freed
    }

    fun getTotalModelsStorageBytes(): Long {
        return listInstalledModels().sumOf { it.sizeBytes }
    }

    private fun resolveFileName(uri: Uri): String? {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    return cursor.getString(0)
                }
            }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun inferQuantization(name: String): String {
        val upper = name.uppercase()
        return listOf("Q4_K_M", "Q4_K_S", "Q4_0", "Q5_K_M", "Q8_0")
            .firstOrNull { upper.contains(it) } ?: "GGUF"
    }

    private fun inferParams(name: String): String {
        val lower = name.lowercase()
        return Regex("""(\d+(?:\.\d+)?b)""").find(lower)?.groupValues?.get(1)?.uppercase() ?: "Unknown"
    }
}
