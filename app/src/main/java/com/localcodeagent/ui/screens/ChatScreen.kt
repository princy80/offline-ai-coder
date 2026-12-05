package com.localcodeagent.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.localcodeagent.storage.ChatMessageEntity
import com.localcodeagent.ui.MainUiState
import com.localcodeagent.ui.theme.*

@Composable
fun ChatScreen(
    state: MainUiState,
    onSendPrompt: (String) -> Unit,
    onCancelGeneration: () -> Unit,
    onNewConversation: () -> Unit,
    onSelectConversation: (Long) -> Unit
) {
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(state.messages.size, state.streamingBuffer) {
        if (state.messages.isNotEmpty()) {
            listState.animateScrollToItem(state.messages.size)
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(DevBackground)) {
        // Conversation history bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(DevSurface)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                state.conversations.forEach { conv ->
                    val selected = conv.id == state.activeConversationId
                    FilterChip(
                        selected = selected,
                        onClick = { onSelectConversation(conv.id) },
                        label = { Text(conv.title, maxLines = 1, fontSize = 12.sp) }
                    )
                }
            }
            IconButton(onClick = onNewConversation) {
                Icon(Icons.Default.Add, contentDescription = "New session", tint = DevAccent)
            }
        }

        // Phase / Model status strip
        if (state.agentPhase != null || state.loadedModelPath == null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(DevSurfaceVariant)
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = state.agentPhase
                        ?: "No model loaded (go to Models tab or send a prompt to auto-load)",
                    color = if (state.agentPhase != null) DevAccent else DevYellow,
                    fontSize = 12.sp
                )
            }
        }

        // Messages list
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 10.dp)
        ) {
            items(state.messages, key = { it.id }) { msg ->
                MessageBubble(msg)
            }
            if (state.streamingBuffer.isNotBlank()) {
                item {
                    MessageBubble(
                        ChatMessageEntity(
                            id = -1L,
                            conversationId = 0L,
                            role = "assistant",
                            content = state.streamingBuffer + "▌"
                        )
                    )
                }
            }
        }

        // Input bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(DevSurface)
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Ask LocalCodeAgent to read, edit, or debug…", fontSize = 13.sp) },
                maxLines = 4,
                enabled = !state.isGenerating
            )
            Spacer(modifier = Modifier.width(8.dp))
            if (state.isGenerating) {
                FilledIconButton(
                    onClick = onCancelGeneration,
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = DevRed)
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Stop")
                }
            } else {
                FilledIconButton(
                    onClick = {
                        val text = input.trim()
                        if (text.isNotEmpty()) {
                            input = ""
                            onSendPrompt(text)
                        }
                    },
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = DevAccent)
                ) {
                    Icon(Icons.Default.Send, contentDescription = "Send")
                }
            }
        }
    }
}

@Composable
private fun MessageBubble(msg: ChatMessageEntity) {
    val isUser = msg.role == "user"
    val isTool = msg.role == "tool"
    val bgColor = when {
        isUser -> DevAccent.copy(alpha = 0.16f)
        isTool -> DevSurfaceVariant
        else -> DevSurface
    }
    val roleLabel = when {
        isUser -> "You"
        isTool -> "Tool: ${msg.toolName ?: "exec"}"
        else -> "Agent"
    }
    val roleColor = when {
        isUser -> DevAccent
        isTool -> DevGreen
        else -> DevTextSecondary
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(bgColor, RoundedCornerShape(8.dp))
            .padding(10.dp)
    ) {
        Text(
            text = roleLabel,
            color = roleColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = msg.content,
            color = DevTextPrimary,
            fontSize = 13.sp,
            fontFamily = if (isTool) FontFamily.Monospace else FontFamily.Default
        )
    }
}
