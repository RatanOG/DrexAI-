package com.example.data

import android.content.Context
import com.example.R
import com.example.firebase.OperationType
import com.example.firebase.handleFirestoreError
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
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

class ChatRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth,
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireAuthenticatedUid(expectedUserId: String): String {
        val uid = auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
        check(uid == expectedUserId) { "Signed-in user mismatch; refusing cross-user operation." }
        return uid
    }

    private fun conversationsCollection(userId: String) =
        db.collection("users").document(userId).collection("conversations")

    private fun messagesCollection(userId: String, conversationId: String) =
        conversationsCollection(userId).document(conversationId).collection("messages")

    fun observeConversations(userId: String): Flow<List<Conversation>> = flow {
        val uid = requireAuthenticatedUid(userId)
        val path = "users/$uid/conversations"
        emitAll(
            conversationsCollection(uid)
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        Conversation::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.updatedAt ?: it.createdAt ?: Timestamp(0, 0) }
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
        val uid = requireAuthenticatedUid(userId)
        require(conversationId.isNotBlank()) { "Conversation ID must not be blank." }
        val path = "users/$uid/conversations/$conversationId/messages"
        emitAll(
            messagesCollection(uid, conversationId)
                .orderBy("sequence", Query.Direction.ASCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        ChatMessage::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedBy { it.sequence }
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
        title: String,
        language: AppLanguage,
        firstMessageText: String,
    ): Result<String> {
        var targetPath = "users/$userId/conversations"
        return try {
            val uid = requireAuthenticatedUid(userId)
            val safeTitle = sanitizeTitle(title)
            val safeText = sanitizeMessageText(firstMessageText)
            val preview = sanitizePreview(safeText)

            val convRef = conversationsCollection(uid).document()
            val convId = convRef.id
            val msgRef = messagesCollection(uid, convId).document()
            targetPath = convRef.path

            val batch = db.batch()
            val conversationPayload = mapOf(
                "userId" to uid,
                "title" to safeTitle,
                "language" to language.code,
                "lastMessagePreview" to preview,
                "messageCount" to 1L,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            val messagePayload = mapOf(
                "userId" to uid,
                "conversationId" to convId,
                "role" to ChatMessage.ROLE_USER,
                "text" to safeText,
                "sequence" to 0L,
                "createdAt" to FieldValue.serverTimestamp(),
            )
            batch.set(convRef, conversationPayload)
            batch.set(msgRef, messagePayload)
            batch.commit().await()
            Result.success(convId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, targetPath)
            Result.failure(e)
        }
    }

    suspend fun appendMessage(
        userId: String,
        conversationId: String,
        role: String,
        text: String,
        sequence: Long,
    ): Result<Unit> {
        var targetPath = "users/$userId/conversations/$conversationId/messages"
        return try {
            val uid = requireAuthenticatedUid(userId)
            require(conversationId.isNotBlank()) { "Conversation ID must not be blank." }
            require(role == ChatMessage.ROLE_USER || role == ChatMessage.ROLE_MODEL) {
                "Unsupported message role: $role"
            }
            val safeText = sanitizeMessageText(text)
            val safeSequence = sequence.coerceIn(0L, MAX_SEQUENCE)
            val preview = sanitizePreview(safeText)

            val convRef = conversationsCollection(uid).document(conversationId)
            val msgRef = messagesCollection(uid, conversationId).document()
            targetPath = msgRef.path

            val batch = db.batch()
            val messagePayload = mapOf(
                "userId" to uid,
                "conversationId" to conversationId,
                "role" to role,
                "text" to safeText,
                "sequence" to safeSequence,
                "createdAt" to FieldValue.serverTimestamp(),
            )
            batch.set(msgRef, messagePayload)
            batch.update(
                convRef,
                mapOf(
                    "lastMessagePreview" to preview,
                    "messageCount" to FieldValue.increment(1L),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            )
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, targetPath)
            Result.failure(e)
        }
    }

    suspend fun renameConversation(
        userId: String,
        conversationId: String,
        newTitle: String,
    ): Result<Unit> {
        val targetPath = "users/$userId/conversations/$conversationId"
        return try {
            val uid = requireAuthenticatedUid(userId)
            require(conversationId.isNotBlank()) { "Conversation ID must not be blank." }
            val safeTitle = sanitizeTitle(newTitle)
            conversationsCollection(uid).document(conversationId)
                .update(
                    mapOf(
                        "title" to safeTitle,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                )
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, targetPath)
            Result.failure(e)
        }
    }

    suspend fun updateConversationLanguage(
        userId: String,
        conversationId: String,
        language: AppLanguage,
    ): Result<Unit> {
        val targetPath = "users/$userId/conversations/$conversationId"
        return try {
            val uid = requireAuthenticatedUid(userId)
            require(conversationId.isNotBlank()) { "Conversation ID must not be blank." }
            conversationsCollection(uid).document(conversationId)
                .update(
                    mapOf(
                        "language" to language.code,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                )
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, targetPath)
            Result.failure(e)
        }
    }

    suspend fun deleteConversation(
        userId: String,
        conversationId: String,
    ): Result<Unit> {
        val targetPath = "users/$userId/conversations/$conversationId"
        return try {
            val uid = requireAuthenticatedUid(userId)
            require(conversationId.isNotBlank()) { "Conversation ID must not be blank." }
            val messagesSnapshot = messagesCollection(uid, conversationId).get().await()
            val messageDocs = messagesSnapshot.documents
            for (chunk in messageDocs.chunked(400)) {
                val batch = db.batch()
                for (doc in chunk) {
                    batch.delete(doc.reference)
                }
                batch.commit().await()
            }
            conversationsCollection(uid).document(conversationId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, targetPath)
            Result.failure(e)
        }
    }

    companion object {
        const val MAX_TITLE_LENGTH = 120
        const val MAX_PREVIEW_LENGTH = 240
        const val MAX_MESSAGE_LENGTH = 32_000
        private const val MAX_SEQUENCE = 100_000L

        fun sanitizeTitle(raw: String): String {
            val cleaned = raw.trim().replace(Regex("\\s+"), " ")
            if (cleaned.isEmpty()) return "New Chat"
            return cleaned.take(MAX_TITLE_LENGTH)
        }

        fun sanitizePreview(raw: String): String =
            raw.trim().replace(Regex("\\s+"), " ").take(MAX_PREVIEW_LENGTH)

        fun sanitizeMessageText(raw: String): String {
            val trimmed = raw.trim()
            require(trimmed.isNotEmpty()) { "Message text cannot be empty." }
            return trimmed.take(MAX_MESSAGE_LENGTH)
        }
    }
}
