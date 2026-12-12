package com.youloge.airtag.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.youloge.airtag.AirtagApp
import com.youloge.airtag.BuildConfig
import com.youloge.airtag.location.LocationForegroundService
import com.youloge.airtag.network.UploadStatus
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class MainUiState(
    val running: Boolean = false,
    val pending: Int = 0,
    val uploaded: Int = 0,
    val online: Boolean = false,
    val uploadText: String = "等待上报",
    val responseText: String = "",
    val requestId: String = "",
    val responseId: String = "",
    val lastSample: String = "尚未收到定位",
    val diagnosticText: String = "",
    val configured: Boolean = true,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as AirtagApp

    private val counts = combine(
        app.pointStore.pendingCount,
        app.pointStore.uploadedCount,
    ) { pending, uploaded -> pending to uploaded }

    private data class UploadView(
        val status: UploadStatus,
        val response: String,
        val requestId: String,
        val responseId: String,
    )

    private val uploadState = combine(
        app.uploadRepository.status,
        app.uploadRepository.lastResponse,
        app.uploadRepository.lastRequestId,
        app.uploadRepository.lastResponseId,
    ) { status, response, requestId, responseId ->
        UploadView(status, response, requestId, responseId)
    }

    private val captureState = combine(
        LocationForegroundService.running,
        LocationForegroundService.lastSampleText,
        LocationForegroundService.diagnosticText,
    ) { running, lastSample, diagnostic -> Triple(running, lastSample, diagnostic) }

    val uiState: StateFlow<MainUiState> = combine(
        captureState,
        uploadState,
        app.networkMonitor.isOnline,
        counts,
    ) { (running, lastSample, diagnostic), upload, online, (pending, uploaded) ->
        MainUiState(
            running = running,
            pending = pending,
            uploaded = uploaded,
            online = online,
            uploadText = when (upload.status) {
                UploadStatus.Idle -> "等待上报"
                UploadStatus.Offline -> "无网络，仅本地缓存"
                is UploadStatus.Uploading -> "正在上报 ${upload.status.count} 条"
                is UploadStatus.Success -> "最近成功上报 ${upload.status.count} 条"
                is UploadStatus.Failed ->
                    "${upload.status.message}，${upload.status.retryInMs / 1000}s 后重试"
            },
            responseText = upload.response,
            requestId = upload.requestId,
            responseId = upload.responseId,
            lastSample = lastSample,
            diagnosticText = diagnostic,
            configured = BuildConfig.UPLOAD_URL.isNotBlank(),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MainUiState())

    fun uploadNow() = app.uploadRepository.uploadNow()
}
