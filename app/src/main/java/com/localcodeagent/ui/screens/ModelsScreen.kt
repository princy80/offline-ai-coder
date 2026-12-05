package com.localcodeagent.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.localcodeagent.inference.ModelConfig
import com.localcodeagent.inference.RecommendedModel
import com.localcodeagent.ui.MainUiState
import com.localcodeagent.ui.theme.*
import kotlin.math.roundToInt

@Composable
fun ModelsScreen(
    state: MainUiState,
    catalog: List<RecommendedModel>,
    onImportGguf: () -> Unit,
    onDownloadModel: (RecommendedModel) -> Unit,
    onLoadModel: (String) -> Unit,
    onUnloadModel: () -> Unit,
    onDeleteModel: (String) -> Unit,
    onClearCache: () -> Unit,
    onUpdateConfig: ((ModelConfig) -> ModelConfig) -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(DevBackground)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Device Telemetry Card
        item {
            val tel = state.telemetry
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(DevSurface, RoundedCornerShape(8.dp))
                    .padding(12.dp)
            ) {
                Text("Device & Memory", color = DevAccent, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Spacer(modifier = Modifier.height(4.dp))
                if (tel != null) {
                    Text(
                        "RAM Free: ${tel.availableRamMb} MB / ${tel.totalRamMb} MB | Thermal: ${tel.thermalStatusLabel}",
                        color = if (tel.isLowMemory || tel.isThermalThrottling) DevYellow else DevTextPrimary,
                        fontSize = 12.sp
                    )
                    Text(
                        "CPU Cores: ${tel.cpuCores} | Vulkan GPU: ${if (state.gpuSupported) "Available" else "CPU-only"} | Models Storage: ${state.totalModelsMb} MB",
                        color = DevTextSecondary,
                        fontSize = 12.sp
                    )
                }
            }
        }

        // Actions: Import GGUF & Clear Cache
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onImportGguf, modifier = Modifier.weight(1f)) {
                    Text("Import .gguf", fontSize = 13.sp)
                }
                OutlinedButton(onClick = onClearCache, modifier = Modifier.weight(1f)) {
                    Text("Clear Cache", fontSize = 13.sp)
                }
            }
        }

        // Download progress
        state.downloadProgress?.let { (name, progress) ->
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(DevSurface, RoundedCornerShape(8.dp))
                        .padding(12.dp)
                ) {
                    Text("Downloading $name (${(progress * 100).roundToInt()}%)", color = DevAccent, fontSize = 12.sp)
                    Spacer(modifier = Modifier.height(6.dp))
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                }
            }
        }

        // Installed Models
        item {
            Text("Installed GGUF Models", color = DevTextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        }
        if (state.installedModels.isEmpty()) {
            item {
                Text(
                    "No models installed. Import a local 1B–3B Q4 .gguf file or download one below.",
                    color = DevTextSecondary,
                    fontSize = 12.sp
                )
            }
        } else {
            items(state.installedModels) { model ->
                val isLoaded = state.loadedModelPath == model.path
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(DevSurface, RoundedCornerShape(8.dp))
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(model.name, color = DevTextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Text(
                            "${model.estimatedParams} • ${model.quantization} • ${model.sizeMb} MB",
                            color = DevTextSecondary,
                            fontSize = 11.sp
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (isLoaded) {
                            OutlinedButton(onClick = onUnloadModel) { Text("Unload", fontSize = 11.sp) }
                        } else {
                            Button(
                                onClick = { onLoadModel(model.path) },
                                enabled = !state.isModelLoading
                            ) { Text("Load", fontSize = 11.sp) }
                        }
                        TextButton(onClick = { onDeleteModel(model.path) }) {
                            Text("Delete", color = DevRed, fontSize = 11.sp)
                        }
                    }
                }
            }
        }

        // Inference Settings
        item {
            val cfg = state.modelConfig
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(DevSurface, RoundedCornerShape(8.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Inference Optimization", color = DevTextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)

                Text("Context Window: ${cfg.contextSize} tokens", color = DevTextSecondary, fontSize = 12.sp)
                Slider(
                    value = cfg.contextSize.toFloat(),
                    onValueChange = { v -> onUpdateConfig { it.copy(contextSize = (v / 512).roundToInt() * 512) } },
                    valueRange = 1024f..4096f,
                    steps = 5
                )

                Text("CPU Threads: ${cfg.threads}", color = DevTextSecondary, fontSize = 12.sp)
                Slider(
                    value = cfg.threads.toFloat(),
                    onValueChange = { v -> onUpdateConfig { it.copy(threads = v.roundToInt()) } },
                    valueRange = 2f..8f,
                    steps = 5
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("GPU Offload (when supported)", color = DevTextPrimary, fontSize = 12.sp)
                    Switch(
                        checked = cfg.useGpu,
                        onCheckedChange = { checked -> onUpdateConfig { it.copy(useGpu = checked) } },
                        enabled = state.gpuSupported
                    )
                }
            }
        }

        // Optional On-Demand Catalog (1B–3B Q4)
        item {
            Text("Recommended 1B–3B Q4 Models (On-Demand)", color = DevTextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        }
        items(catalog) { rec ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(DevSurface, RoundedCornerShape(8.dp))
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(rec.displayName, color = DevTextPrimary, fontSize = 13.sp)
                    Text(
                        "${rec.params} • ${rec.quantization} • ~${rec.approxSizeMb} MB (Min ${rec.minRamMb} MB RAM)",
                        color = DevTextSecondary,
                        fontSize = 11.sp
                    )
                }
                OutlinedButton(
                    onClick = { onDownloadModel(rec) },
                    enabled = state.downloadProgress == null
                ) {
                    Text("Get", fontSize = 12.sp)
                }
            }
        }
    }
}
