package com.omniformat.app.data.history

import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

data class TaskSecrets(
    val archivePassword: String,
    val pdfProtectPassword: String
)

/**
 * Process-local in-memory vault holding transient archive / PDF passwords for active tasks.
 * Secrets are never persisted to disk and are purged once a task finishes, fails, is cancelled,
 * deleted, or when the process exits.
 */
@Singleton
class TaskPasswordVault @Inject constructor() {
    private val secrets = ConcurrentHashMap<String, TaskSecrets>()

    fun put(taskId: String, archivePassword: String, pdfProtectPassword: String) {
        if (taskId.isBlank()) return
        if (archivePassword.isBlank() && pdfProtectPassword.isBlank()) {
            secrets.remove(taskId)
        } else {
            secrets[taskId] = TaskSecrets(
                archivePassword = archivePassword,
                pdfProtectPassword = pdfProtectPassword
            )
        }
    }

    fun get(taskId: String): TaskSecrets? = if (taskId.isBlank()) null else secrets[taskId]

    fun clear(taskId: String) {
        if (taskId.isBlank()) return
        secrets.remove(taskId)
    }

    fun clearAll() {
        secrets.clear()
    }
}
