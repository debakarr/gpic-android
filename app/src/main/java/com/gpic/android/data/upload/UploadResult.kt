package com.gpic.android.data.upload

import com.gpic.android.data.auth.Credential

data class UploadResult(
    val filePath: String,
    val fileName: String,
    val success: Boolean,
    val mediaKey: String = "",
    val error: String = "",
    val skipped: Boolean = false,
    val rejected: Boolean = false,
)

data class UploadTarget(
    val credential: Credential,
    val fileKeys: Set<String>? = null,
)

data class TargetUploadResult(
    val accountId: String,
    val email: String,
    val results: List<UploadResult>,
    val uploaded: Int,
    val skipped: Int,
    val failed: Int,
    val error: String?,
)
