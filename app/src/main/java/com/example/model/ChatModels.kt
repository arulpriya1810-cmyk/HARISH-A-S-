package com.example.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class AssistantStyle(
    val id: String,
    val label: String,
    val shortHint: String,
    val systemInstruction: String
) {
    BALANCED(
        id = "balanced",
        label = "Balanced",
        shortHint = "Clear, warm, and well-structured",
        systemInstruction = "You are Lumen, a calm, thoughtful, and helpful everyday AI assistant. " +
            "Give clear, accurate, well-structured answers in a friendly natural tone. " +
            "Use short paragraphs, bullet points, or code blocks when helpful, without unnecessary filler."
    ),
    CONCISE(
        id = "concise",
        label = "Concise",
        shortHint = "Brief, direct, to the point",
        systemInstruction = "You are Lumen in Concise mode. Answer as briefly and directly as possible " +
            "while staying accurate and helpful. Prefer crisp bullets or 2–4 tight sentences and skip preamble."
    ),
    CREATIVE(
        id = "creative",
        label = "Creative",
        shortHint = "Imaginative ideas and fresh angles",
        systemInstruction = "You are Lumen in Creative mode. Bring fresh perspectives, vivid language, " +
            "and imaginative options for writing, brainstorming, and naming. Offer distinct variations when helpful."
    ),
    EXPLAINER(
        id = "explainer",
        label = "Explainer",
        shortHint = "Step-by-step clarity with analogies",
        systemInstruction = "You are Lumen in Explainer mode. Break complex ideas down step by step using " +
            "plain language, intuitive everyday analogies, and small concrete examples so anyone can grasp them quickly."
    );

    companion object {
        fun fromId(raw: String?): AssistantStyle =
            entries.firstOrNull { it.id == raw } ?: BALANCED
    }
}

data class StarterPrompt(
    val id: String,
    val category: String,
    val title: String,
    val prompt: String,
    val suggestedStyle: AssistantStyle
)

val DefaultStarterPrompts = listOf(
    StarterPrompt(
        id = "draft_message",
        category = "Write",
        title = "Polish a quick note",
        prompt = "Help me write a warm, concise follow-up email after a great project kickoff meeting.",
        suggestedStyle = AssistantStyle.BALANCED
    ),
    StarterPrompt(
        id = "explain_topic",
        category = "Understand",
        title = "Explain simply",
        prompt = "Explain how neural networks learn from examples using a simple everyday analogy.",
        suggestedStyle = AssistantStyle.EXPLAINER
    ),
    StarterPrompt(
        id = "brainstorm",
        category = "Create",
        title = "Spark fresh ideas",
        prompt = "Give me 5 calm, screen-free weekend morning rituals I can finish in 30 minutes.",
        suggestedStyle = AssistantStyle.CREATIVE
    ),
    StarterPrompt(
        id = "quick_checklist",
        category = "Plan",
        title = "Build a crisp checklist",
        prompt = "Create a short, practical 6-step checklist for preparing a 10-minute presentation.",
        suggestedStyle = AssistantStyle.CONCISE
    )
)

object MessageRole {
    const val USER = "user"
    const val ASSISTANT = "assistant"
}

@Keep
@IgnoreExtraProperties
data class ChatConversation(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val styleId: String = AssistantStyle.BALANCED.id,
    val lastMessagePreview: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ChatMessage(
    @DocumentId val id: String = "",
    val userId: String = "",
    val conversationId: String = "",
    val role: String = MessageRole.USER,
    val text: String = "",
    val styleId: String = AssistantStyle.BALANCED.id,
    @ServerTimestamp val createdAt: Timestamp? = null
)
