package com.localcodeagent.inference

data class ModelConfig(
    val contextSize: Int = 2048,
    val maxTokens: Int = 512,
    val threads: Int = 4,
    val temperature: Float = 0.2f,
    val topP: Float = 0.9f,
    val useGpu: Boolean = false,
    val gpuLayers: Int = 16,
    val useMmap: Boolean = true,
    val autoUnloadMinutes: Int = 5
)

data class LocalModelInfo(
    val name: String,
    val path: String,
    val sizeBytes: Long,
    val quantization: String,
    val estimatedParams: String
) {
    val sizeMb: Long get() = sizeBytes / (1024 * 1024)
}

data class RecommendedModel(
    val id: String,
    val displayName: String,
    val params: String,
    val quantization: String,
    val approxSizeMb: Int,
    val minRamMb: Int,
    val downloadUrl: String,
    val fileName: String
)

object ModelCatalog {
    /**
     * Curated 1B–3B Q4_K_M coding models optimized for mobile RAM & speed.
     * Downloaded ONLY when explicitly requested by the user.
     */
    val recommended = listOf(
        RecommendedModel(
            id = "qwen2.5-coder-1.5b-q4",
            displayName = "Qwen2.5-Coder 1.5B Instruct (Q4_K_M)",
            params = "1.5B",
            quantization = "Q4_K_M",
            approxSizeMb = 986,
            minRamMb = 2048,
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-Coder-1.5B-Instruct-GGUF/resolve/main/qwen2.5-coder-1.5b-instruct-q4_k_m.gguf",
            fileName = "qwen2.5-coder-1.5b-instruct-q4_k_m.gguf"
        ),
        RecommendedModel(
            id = "qwen2.5-coder-3b-q4",
            displayName = "Qwen2.5-Coder 3B Instruct (Q4_K_M)",
            params = "3B",
            quantization = "Q4_K_M",
            approxSizeMb = 1930,
            minRamMb = 4096,
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-Coder-3B-Instruct-GGUF/resolve/main/qwen2.5-coder-3b-instruct-q4_k_m.gguf",
            fileName = "qwen2.5-coder-3b-instruct-q4_k_m.gguf"
        ),
        RecommendedModel(
            id = "deepseek-coder-1.3b-q4",
            displayName = "DeepSeek-Coder 1.3B Instruct (Q4_K_M)",
            params = "1.3B",
            quantization = "Q4_K_M",
            approxSizeMb = 870,
            minRamMb = 2048,
            downloadUrl = "https://huggingface.co/TheBloke/deepseek-coder-1.3b-instruct-GGUF/resolve/main/deepseek-coder-1.3b-instruct.Q4_K_M.gguf",
            fileName = "deepseek-coder-1.3b-instruct.Q4_K_M.gguf"
        )
    )
}
