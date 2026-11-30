package com.example.data

import android.content.Context
import com.example.R
import com.example.firebase.OperationType
import com.example.firebase.handleFirestoreError
import com.example.model.DetectedFieldDraft
import com.example.model.FormFieldItem
import com.example.model.FormSession
import com.example.model.SupportedLanguage
import com.example.model.UserPreferences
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

class FirestoreSessionRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
    }

    fun observePreferences(userId: String): Flow<UserPreferences?> = flow {
        val uid = requireUserId()
        require(uid == userId) { "Authenticated user mismatch." }
        val path = "users/$uid"
        emitAll(
            db.collection("users").document(uid)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObject(
                        UserPreferences::class.java,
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
                        handleFirestoreError(exceptionToLog, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    suspend fun ensureUserProfile(
        userId: String,
        email: String?,
        displayName: String?
    ): Result<Unit> {
        val path = "users/$userId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user changed; refusing cross-user profile write." }
            val docRef = db.collection("users").document(uid)
            val existingSnap = docRef.get().await()
            val safeName = displayName?.trim()?.take(120)?.takeIf { it.isNotEmpty() }
            val safeEmail = email?.trim()?.take(254)?.takeIf { it.isNotEmpty() }

            if (!existingSnap.exists()) {
                val payload = buildMap<String, Any> {
                    put("uid", uid)
                    put("userId", uid)
                    if (safeEmail != null) {
                        put("email", safeEmail)
                    }
                    if (safeName != null) {
                        put("displayName", safeName)
                    }
                    put("preferredLanguage", SupportedLanguage.KANNADA.code)
                    put("slowSpeech", false)
                    put("createdAt", FieldValue.serverTimestamp())
                    put("updatedAt", FieldValue.serverTimestamp())
                }
                docRef.set(payload).await()
            } else {
                val existingUid = existingSnap.getString("uid")
                val existingEmail = existingSnap.getString("email")
                val existingName = existingSnap.getString("displayName")
                val needsSync = existingUid.isNullOrBlank() ||
                    (safeEmail != null && existingEmail != safeEmail) ||
                    (safeName != null && existingName != safeName)

                if (needsSync) {
                    val updates = buildMap<String, Any> {
                        if (existingUid.isNullOrBlank()) {
                            put("uid", uid)
                        }
                        if (safeEmail != null && existingEmail != safeEmail) {
                            put("email", safeEmail)
                        }
                        if (safeName != null && existingName != safeName) {
                            put("displayName", safeName)
                        }
                        put("updatedAt", FieldValue.serverTimestamp())
                    }
                    docRef.update(updates).await()
                }
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun savePreferences(
        userId: String,
        language: SupportedLanguage,
        slowSpeech: Boolean,
        email: String?,
        displayName: String?
    ): Result<Unit> {
        val path = "users/$userId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user changed; refusing cross-user write." }
            val docRef = db.collection("users").document(uid)
            val existingSnap = docRef.get().await()
            val safeName = displayName?.trim()?.take(120)?.takeIf { it.isNotEmpty() }
            val safeEmail = email?.trim()?.take(254)?.takeIf { it.isNotEmpty() }

            if (existingSnap.exists()) {
                val updates = buildMap<String, Any> {
                    if (existingSnap.getString("uid").isNullOrBlank()) {
                        put("uid", uid)
                    }
                    put("preferredLanguage", language.code)
                    put("slowSpeech", slowSpeech)
                    if (safeEmail != null) {
                        put("email", safeEmail)
                    }
                    if (safeName != null) {
                        put("displayName", safeName)
                    }
                    put("updatedAt", FieldValue.serverTimestamp())
                }
                docRef.update(updates).await()
            } else {
                val payload = buildMap<String, Any> {
                    put("uid", uid)
                    put("userId", uid)
                    if (safeEmail != null) {
                        put("email", safeEmail)
                    }
                    if (safeName != null) {
                        put("displayName", safeName)
                    }
                    put("preferredLanguage", language.code)
                    put("slowSpeech", slowSpeech)
                    put("createdAt", FieldValue.serverTimestamp())
                    put("updatedAt", FieldValue.serverTimestamp())
                }
                docRef.set(payload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    fun observeSessions(userId: String): Flow<List<FormSession>> = flow {
        val uid = requireUserId()
        require(uid == userId) { "Authenticated user mismatch." }
        val path = "users/$uid/sessions"
        emitAll(
            db.collection("users").document(uid).collection("sessions")
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        FormSession::class.java,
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

    fun observeSession(userId: String, sessionId: String): Flow<FormSession?> = flow {
        val uid = requireUserId()
        require(uid == userId && sessionId.isNotBlank()) { "Invalid session reference." }
        val path = "users/$uid/sessions/$sessionId"
        emitAll(
            db.collection("users").document(uid).collection("sessions").document(sessionId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObject(
                        FormSession::class.java,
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
                        handleFirestoreError(exceptionToLog, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    fun observeFields(userId: String, sessionId: String): Flow<List<FormFieldItem>> = flow {
        val uid = requireUserId()
        require(uid == userId && sessionId.isNotBlank()) { "Invalid session reference." }
        val path = "users/$uid/sessions/$sessionId/fields"
        emitAll(
            db.collection("users").document(uid).collection("sessions").document(sessionId)
                .collection("fields")
                .orderBy("fieldOrder", Query.Direction.ASCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        FormFieldItem::class.java,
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

    suspend fun createSessionWithFields(
        userId: String,
        formTitle: String,
        formCategory: String,
        language: SupportedLanguage,
        sensitiveDetected: Boolean,
        fields: List<DetectedFieldDraft>
    ): Result<String> {
        val sessionId = "sess_${System.currentTimeMillis()}"
        val path = "users/$userId/sessions/$sessionId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user changed; refusing cross-user write." }
            val boundedFields = fields.take(50)
            val uncertainCount = boundedFields.count { it.uncertain }.toLong()

            val sessionRef = db.collection("users").document(uid).collection("sessions").document(sessionId)
            val safeTitle = formTitle.trim().take(160).ifBlank { "Physical Application Form" }
            val safeCategory = if (formCategory in ALLOWED_CATEGORIES) formCategory else "General"

            val sessionPayload = mapOf(
                "userId" to uid,
                "formTitle" to safeTitle,
                "formCategory" to safeCategory,
                "languageCode" to language.code,
                "status" to "in_progress",
                "sensitiveDetected" to sensitiveDetected,
                "consentGranted" to true,
                "totalFields" to boundedFields.size.toLong(),
                "completedFields" to 0L,
                "skippedFields" to 0L,
                "uncertainFields" to uncertainCount,
                "currentFieldIndex" to 0L,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )

            val batch = db.batch()
            batch.set(sessionRef, sessionPayload)

            boundedFields.forEachIndexed { idx, draft ->
                val fieldId = draft.fieldId.ifBlank { "field_$idx" }
                val fieldRef = sessionRef.collection("fields").document(fieldId)
                val safeType = if (draft.fieldType in ALLOWED_FIELD_TYPES) draft.fieldType else "text"
                val xMin = draft.xMin.coerceIn(0.0, 1.0)
                val yMin = draft.yMin.coerceIn(0.0, 1.0)
                val xMax = draft.xMax.coerceIn(xMin, 1.0)
                val yMax = draft.yMax.coerceIn(yMin, 1.0)
                val fieldPayload = mapOf(
                    "fieldId" to fieldId,
                    "fieldOrder" to idx.toLong(),
                    "label" to draft.label.trim().take(160).ifBlank { "Field ${idx + 1}" },
                    "normalizedLabel" to draft.normalizedLabel.trim().take(160),
                    "fieldType" to safeType,
                    "questionEn" to draft.questionEn.trim().take(400),
                    "questionHi" to draft.questionHi.trim().take(400),
                    "questionKn" to draft.questionKn.trim().take(400),
                    "explanationEn" to draft.explanationEn.trim().take(600),
                    "explanationHi" to draft.explanationHi.trim().take(600),
                    "explanationKn" to draft.explanationKn.trim().take(600),
                    "writingGuidanceEn" to draft.writingGuidanceEn.trim().take(400),
                    "writingGuidanceHi" to draft.writingGuidanceHi.trim().take(400),
                    "writingGuidanceKn" to draft.writingGuidanceKn.trim().take(400),
                    "status" to if (draft.uncertain) "uncertain" else "pending",
                    "answerValue" to "",
                    "uncertain" to draft.uncertain,
                    "requiredField" to draft.requiredField,
                    "uncertaintyReason" to draft.uncertaintyReason.trim().take(300),
                    "ocrText" to draft.ocrText.trim().take(300),
                    "confidence" to draft.confidence.coerceIn(0.0, 1.0),
                    "xMin" to xMin,
                    "yMin" to yMin,
                    "xMax" to xMax,
                    "yMax" to yMax,
                    "sourceImageWidth" to draft.sourceImageWidth.coerceIn(0, 20_000).toLong(),
                    "sourceImageHeight" to draft.sourceImageHeight.coerceIn(0, 20_000).toLong(),
                    "pageIndex" to draft.pageIndex.coerceIn(0, 20).toLong(),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                batch.set(fieldRef, fieldPayload)
            }

            batch.commit().await()
            Result.success(sessionId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateFieldAnswer(
        userId: String,
        sessionId: String,
        fieldId: String,
        status: String,
        answerValue: String,
        uncertain: Boolean,
        uncertaintyReason: String
    ): Result<Unit> {
        val path = "users/$userId/sessions/$sessionId/fields/$fieldId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user changed; refusing cross-user write." }
            require(sessionId.isNotBlank() && fieldId.isNotBlank()) { "Session/field ID required." }
            val safeStatus = if (status in ALLOWED_FIELD_STATUS) status else "pending"
            db.collection("users").document(uid)
                .collection("sessions").document(sessionId)
                .collection("fields").document(fieldId)
                .update(
                    mapOf(
                        "status" to safeStatus,
                        "answerValue" to answerValue.trim().take(500),
                        "uncertain" to uncertain,
                        "uncertaintyReason" to uncertaintyReason.trim().take(300),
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

    suspend fun updateFieldBoundingBox(
        userId: String,
        sessionId: String,
        fieldId: String,
        xMin: Double,
        yMin: Double,
        xMax: Double,
        yMax: Double,
        currentStatus: String
    ): Result<Unit> {
        val path = "users/$userId/sessions/$sessionId/fields/$fieldId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user changed; refusing cross-user write." }
            require(sessionId.isNotBlank() && fieldId.isNotBlank()) { "Session/field ID required." }
            val safeLeft = xMin.coerceIn(0.0, 0.98)
            val safeTop = yMin.coerceIn(0.0, 0.98)
            val safeRight = xMax.coerceIn(safeLeft, 1.0)
            val safeBottom = yMax.coerceIn(safeTop, 1.0)
            val nextStatus = if (currentStatus == "uncertain") "pending" else currentStatus
            val safeStatus = if (nextStatus in ALLOWED_FIELD_STATUS) nextStatus else "pending"
            db.collection("users").document(uid)
                .collection("sessions").document(sessionId)
                .collection("fields").document(fieldId)
                .update(
                    mapOf(
                        "xMin" to safeLeft,
                        "yMin" to safeTop,
                        "xMax" to safeRight,
                        "yMax" to safeBottom,
                        "confidence" to 1.0,
                        "uncertain" to false,
                        "uncertaintyReason" to "",
                        "status" to safeStatus,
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

    suspend fun updateSessionProgress(
        userId: String,
        sessionId: String,
        language: SupportedLanguage,
        status: String,
        completedFields: Int,
        skippedFields: Int,
        uncertainFields: Int,
        currentFieldIndex: Int
    ): Result<Unit> {
        val path = "users/$userId/sessions/$sessionId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user changed; refusing cross-user write." }
            require(sessionId.isNotBlank()) { "Session ID required." }
            val safeStatus = if (status in ALLOWED_SESSION_STATUS) status else "in_progress"
            db.collection("users").document(uid)
                .collection("sessions").document(sessionId)
                .update(
                    mapOf(
                        "languageCode" to language.code,
                        "status" to safeStatus,
                        "completedFields" to completedFields.coerceIn(0, 50).toLong(),
                        "skippedFields" to skippedFields.coerceIn(0, 50).toLong(),
                        "uncertainFields" to uncertainFields.coerceIn(0, 50).toLong(),
                        "currentFieldIndex" to currentFieldIndex.coerceIn(0, 50).toLong(),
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

    suspend fun deleteSession(userId: String, sessionId: String): Result<Unit> {
        val path = "users/$userId/sessions/$sessionId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user changed; refusing cross-user delete." }
            require(sessionId.isNotBlank()) { "Session ID required." }

            val sessionRef = db.collection("users").document(uid)
                .collection("sessions").document(sessionId)
            val fieldsSnapshot = sessionRef.collection("fields").get().await()

            val batch = db.batch()
            fieldsSnapshot.documents.forEach { doc ->
                batch.delete(doc.reference)
            }
            batch.delete(sessionRef)
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    companion object {
        private val ALLOWED_CATEGORIES = setOf("Government", "Banking", "Hospital", "Education", "General")
        private val ALLOWED_FIELD_TYPES = setOf(
            "text", "date", "phone", "pincode", "checkbox", "signature", "number", "address"
        )
        private val ALLOWED_FIELD_STATUS = setOf("pending", "confirmed", "skipped", "uncertain")
        private val ALLOWED_SESSION_STATUS = setOf("in_progress", "paused", "reviewing", "completed")
    }
}
