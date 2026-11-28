package com.example.data

import com.example.model.AssistantStyle
import com.example.model.ChatMessage
import com.example.model.MessageRole
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.content
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapNotNull
import java.util.concurrent.ConcurrentHashMap

class ChatAiRepository {
    // Models are created lazily on first inference for each assistant style so Firebase.ai
    // is never evaluated eagerly during construction or before App Check is installed.
    private val modelsByStyle = ConcurrentHashMap<AssistantStyle, GenerativeModel>()

    private fun modelFor(style: AssistantStyle): GenerativeModel {
        return modelsByStyle.getOrPut(style) {
            Firebase.ai.generativeModel(
                modelName = MODEL_NAME,
                systemInstruction = content {
                    text(style.systemInstruction)
                }
            )
        }
    }

    fun streamReply(
        priorMessages: List<ChatMessage>,
        userPrompt: String,
        style: AssistantStyle
    ): Flow<String> {
        val model = modelFor(style)
        val historyContent = priorMessages
            .takeLast(MAX_CONTEXT_TURNS)
            .filter { it.text.isNotBlank() }
            .map { message ->
                val geminiRole = if (message.role == MessageRole.ASSISTANT) "model" else "user"
                content(role = geminiRole) {
                    text(message.text)
                }
            }

        val chat = model.startChat(history = historyContent)
        return chat.sendMessageStream(userPrompt).mapNotNull { chunk ->
            chunk.text?.takeIf { it.isNotEmpty() }
        }
    }

    private companion object {
        const val MODEL_NAME = "gemini-3.8-flash"
        const val MAX_CONTEXT_TURNS = 24
    }
}
