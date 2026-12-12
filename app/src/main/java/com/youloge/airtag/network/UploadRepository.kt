package com.youloge.airtag.network

import com.youloge.airtag.BuildConfig
import com.youloge.airtag.data.LocationDao
import com.youloge.airtag.data.LocationPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.UUID
import kotlin.math.min

sealed interface UploadStatus {
    data object Idle : UploadStatus
    data object Offline : UploadStatus
    data class Uploading(val count: Int) : UploadStatus
    data class Success(val count: Int) : UploadStatus
    data class Failed(val message: String, val retryInMs: Long) : UploadStatus
}

/**
 * 网络恢复后批量上报：最多 50 条/批，明文 JSON {id, points}，成功标记 uploaded=1，
 * 失败保留点位并按指数退避重试。
 */
class UploadRepository(
    private val dao: LocationDao,
    private val networkMonitor: NetworkMonitor,
    private val client: OkHttpClient = OkHttpClient(),
) {
    companion object {
        const val BATCH_SIZE = 50
        private const val RETENTION_DAYS = 7L
        private const val BASE_DELAY_MS = 10_000L
        private const val MAX_DELAY_MS = 15 * 60_000L
    }

    private sealed interface SendResult {
        data object Ok : SendResult
        data class Error(val message: String) : SendResult
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _status = MutableStateFlow<UploadStatus>(UploadStatus.Idle)
    val status: StateFlow<UploadStatus> = _status.asStateFlow()

    private val _lastResponse = MutableStateFlow("")
    /** 最近一次服务端返回的原始 JSON，供界面展示。 */
    val lastResponse: StateFlow<String> = _lastResponse.asStateFlow()

    private val _lastRequestId = MutableStateFlow("")
    /** 本次请求提交的 uuid。 */
    val lastRequestId: StateFlow<String> = _lastRequestId.asStateFlow()

    private val _lastResponseId = MutableStateFlow("")
    /** 服务端原路返回的 id，仅展示不校验。 */
    val lastResponseId: StateFlow<String> = _lastResponseId.asStateFlow()

    private var retryJob: Job? = null
    private var failures = 0

    fun start() {
        scope.launch {
            networkMonitor.isOnline.collect { online ->
                if (online) {
                    failures = 0
                    uploadNow()
                } else {
                    retryJob?.cancel()
                    _status.value = UploadStatus.Offline
                }
            }
        }
    }

    /** 供界面手动重试。 */
    fun uploadNow() {
        retryJob?.cancel()
        retryJob = scope.launch { drain() }
    }

    private suspend fun drain() {
        while (currentCoroutineContext().isActive) {
            if (!networkMonitor.isOnline.value) {
                _status.value = UploadStatus.Offline
                return
            }

            val batch = dao.pending(BATCH_SIZE)
            if (batch.isEmpty()) {
                _status.value = UploadStatus.Idle
                return
            }

            _status.value = UploadStatus.Uploading(batch.size)
            when (val result = send(batch)) {
                is SendResult.Ok -> {
                    dao.markUploaded(batch.map { it.id })
                    dao.deleteUploadedBefore(
                        System.currentTimeMillis() - RETENTION_DAYS * 24L * 60L * 60L * 1000L,
                    )
                    failures = 0
                    _status.value = UploadStatus.Success(batch.size)
                    // 继续循环，直到没有待上报点位
                }

                is SendResult.Error -> {
                    failures++
                    val shift = (failures - 1).coerceAtMost(10)
                    val retryInMs = min(BASE_DELAY_MS shl shift, MAX_DELAY_MS)
                    _status.value = UploadStatus.Failed(result.message, retryInMs)
                    delay(retryInMs)
                }
            }
        }
    }

    private fun send(points: List<LocationPoint>): SendResult {
        val url = BuildConfig.UPLOAD_URL
        if (url.isBlank()) {
            _lastResponse.value = "未配置服务器地址"
            return SendResult.Error("未配置服务器地址")
        }

        val requestId = UUID.randomUUID().toString()
        _lastRequestId.value = requestId
        _lastResponseId.value = ""

        return try {
            val json = TrackJson.encode(requestId, points)
            val body = json.toByteArray(Charsets.UTF_8)
                .toRequestBody("application/json".toMediaType())
            val request = Request.Builder()
                .url(url)
                .header("Content-Type", "application/json")
                .header("Organization", BuildConfig.API_KEY)
                .post(body)
                .build()

            client.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                _lastResponse.value = raw.ifBlank { "(空响应)" }
                _lastResponseId.value = TrackJson.responseId(raw)
                when {
                    !response.isSuccessful ->
                        SendResult.Error("服务端返回 HTTP ${response.code}")

                    !TrackJson.responseOk(raw) ->
                        SendResult.Error("服务端返回业务错误")

                    else -> SendResult.Ok
                }
            }
        } catch (_: IOException) {
            _lastResponse.value = "无响应（网络请求失败）"
            SendResult.Error("网络请求失败")
        } catch (_: IllegalArgumentException) {
            _lastResponse.value = "服务器地址不合法"
            SendResult.Error("服务器地址不合法")
        } catch (t: Throwable) {
            // 服务端返回内容异常也不允许击穿后台协程导致应用崩溃。
            _lastResponse.value = "处理响应失败：${t.javaClass.simpleName}"
            SendResult.Error("处理响应失败")
        }
    }
}
