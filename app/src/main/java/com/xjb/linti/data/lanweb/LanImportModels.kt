package com.xjb.linti.data.lanweb

import com.xjb.linti.domain.ImportMethod
import org.json.JSONObject

/**
 * 局域网 import-studio 与 Android 并行导入队列之间的桥接 DTO。
 * 任务进度由 ImportOcrCoordinator 的同一份任务表投影而来，避免维护第二套队列。
 */
data class LanImportTaskDto(
    val taskId: Long,
    val fileName: String,
    val progressText: String,
    val method: String,
    val kind: String?,
    val status: String,
    val queuePosition: Int,
    val error: String?,
    val createdAt: Long,
)

data class LanImportPreviewPage(
    val page: Int,
    val url: String,
)

data class LanImportPreviewBytes(
    val bytes: ByteArray,
    val contentType: String,
)

sealed interface LanImportMutationOutcome {
    data class Success(val payload: JSONObject) : LanImportMutationOutcome
    data class Conflict(val latest: JSONObject) : LanImportMutationOutcome
    data class Invalid(
        val status: Int,
        val code: String,
        val message: String,
    ) : LanImportMutationOutcome
    data class NotFound(val code: String, val message: String) : LanImportMutationOutcome
}

/**
 * ImportOcrCoordinator 实现的队列接口：粘贴文本 / 上传文件都进入同一并行队列。
 */
interface LanImportQueue {
    fun enqueuePaste(rawText: String, method: ImportMethod): Long?
    fun enqueueUploadedFile(
        fileName: String,
        mimeType: String?,
        bytes: ByteArray,
        method: ImportMethod,
    ): Long?

    fun snapshotTasks(): List<LanImportTaskDto>

    fun notifyExternalReviewChanged(jobId: Long) {}
}

data class LanImportUploadRequest(
    val fileName: String,
    val mimeType: String?,
    val bytes: ByteArray,
    val method: ImportMethod,
)
