package com.example.data

import android.content.Context
import com.example.R
import com.example.firebase.OperationType
import com.example.firebase.handleFirestoreError
import com.example.model.AssistantStyle
import com.example.model.ChatConversation
import com.example.model.ChatMessage
import com.example.model.MessageRole
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class ChatHistoryRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(expectedUserId: String): String {
        val uid = auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
        check(uid == expectedUserId) { "Signed-in user changed; refusing cross-user operation." }
        return uid
    }

    private fun conversationsCollection(userId: String) =
        db.collection("users").document(userId).collection("conversations")

    private fun messagesCollection(userId: String, conversationId: String) =
        conversationsCollection(userId).document(conversationId).collection("messages")

    fun observeConversations(userId: String): Flow<List<ChatConversation>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/conversations"
        emitAll(
            conversationsCollection(uid)
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        ChatConversation::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeMessages(userId: String, conversationId: String): Flow<List<ChatMessage>> = flow {
        val uid = requireUserId(userId)
        require(conversationId.isNotBlank()) { "Conversation ID must not be blank." }
        val path = "users/$uid/conversations/$conversationId/messages"
        emitAll(
            messagesCollection(uid, conversationId)
                .orderBy("createdAt", Query.Direction.ASCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        ChatMessage::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun createConversationWithFirstMessage(
        userId: String,
        userText: String,
        style: AssistantStyle
    ): Result<String> {
        var path = "users/$userId/conversations"
        return try {
            val uid = requireUserId(userId)
            val cleanText = sanitizeMessageText(userText)
            require(cleanText.isNotEmpty()) { "Message text cannot be empty." }

            val convRef = conversationsCollection(uid).document()
            val msgRef = convRef.collection("messages").document()
            path = convRef.path

            val title = buildConversationTitle(cleanText)
            val preview = buildPreview(cleanText)

            val convPayload = mapOf(
                "userId" to uid,
                "title" to title,
                "styleId" to style.id,
                "lastMessagePreview" to preview,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )

            val msgPayload = mapOf(
                "userId" to uid,
                "conversationId" to convRef.id,
                "role" to MessageRole.USER,
                "text" to cleanText,
                "styleId" to style.id,
                "createdAt" to FieldValue.serverTimestamp()
            )

            val batch = db.batch()
            batch.set(convRef, convPayload)
            batch.set(msgRef, msgPayload)
            batch.commit().await()

            Result.success(convRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun appendMessage(
        userId: String,
        conversationId: String,
        role: String,
        text: String,
        style: AssistantStyle
    ): Result<String> {
        var path = "users/$userId/conversations/$conversationId/messages"
        return try {
            val uid = requireUserId(userId)
            require(conversationId.isNotBlank()) { "Conversation ID must not be blank." }
            require(role == MessageRole.USER || role == MessageRole.ASSISTANT) {
                "Unsupported message role: $role"
            }
            val cleanText = sanitizeMessageText(text)
            require(cleanText.isNotEmpty()) { "Message text cannot be empty." }

            val convRef = conversationsCollection(uid).document(conversationId)
            val msgRef = convRef.collection("messages").document()
            path = msgRef.path

            val msgPayload = mapOf(
                "userId" to uid,
                "conversationId" to conversationId,
                "role" to role,
                "text" to cleanText,
                "styleId" to style.id,
                "createdAt" to FieldValue.serverTimestamp()
            )

            val convUpdate = mapOf(
                "styleId" to style.id,
                "lastMessagePreview" to buildPreview(cleanText),
                "updatedAt" to FieldValue.serverTimestamp()
            )

            val batch = db.batch()
            batch.set(msgRef, msgPayload)
            batch.update(convRef, convUpdate)
            batch.commit().await()

            Result.success(msgRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun updateConversationStyle(
        userId: String,
        conversationId: String,
        style: AssistantStyle
    ): Result<Unit> {
        val path = "users/$userId/conversations/$conversationId"
        return try {
            val uid = requireUserId(userId)
            require(conversationId.isNotBlank()) { "Conversation ID must not be blank." }
            conversationsCollection(uid)
                .document(conversationId)
                .update(
                    mapOf(
                        "styleId" to style.id,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteConversation(userId: String, conversationId: String): Result<Unit> {
        val path = "users/$userId/conversations/$conversationId"
        return try {
            val uid = requireUserId(userId)
            require(conversationId.isNotBlank()) { "Conversation ID must not be blank." }
            val convRef = conversationsCollection(uid).document(conversationId)
            val messagesSnapshot = convRef.collection("messages").get().await()

            // Delete messages in safe batch chunks (Firestore limit 500 ops per batch)
            messagesSnapshot.documents.chunked(400).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { doc -> batch.delete(doc.reference) }
                batch.commit().await()
            }

            convRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    private fun sanitizeMessageText(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.length > MAX_MESSAGE_LENGTH) {
            trimmed.take(MAX_MESSAGE_LENGTH)
        } else {
            trimmed
        }
    }

    private fun buildConversationTitle(rawText: String): String {
        val singleLine = rawText.replace(Regex("\\s+"), " ").trim()
        if (singleLine.isEmpty()) return "New conversation"
        return if (singleLine.length <= MAX_TITLE_LENGTH) {
            singleLine
        } else {
            singleLine.take(MAX_TITLE_LENGTH - 1).trimEnd() + "…"
        }
    }

    private fun buildPreview(rawText: String): String {
        val singleLine = rawText.replace(Regex("\\s+"), " ").trim()
        return if (singleLine.length <= MAX_PREVIEW_LENGTH) {
            singleLine
        } else {
            singleLine.take(MAX_PREVIEW_LENGTH - 1).trimEnd() + "…"
        }
    }

    private companion object {
        const val MAX_TITLE_LENGTH = 80
        const val MAX_PREVIEW_LENGTH = 200
        const val MAX_MESSAGE_LENGTH = 32000
    }
}
