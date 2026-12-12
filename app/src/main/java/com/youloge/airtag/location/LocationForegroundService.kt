package com.youloge.airtag.location

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.youloge.airtag.AirtagApp
import com.youloge.airtag.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * 常驻前台定位服务。移动时 15s 高精度采样，静止后降到 4min 低功耗采样。
 */
class LocationForegroundService : LifecycleService() {
    companion object {
        private const val TAG = "TrackService"
        private const val CHANNEL_ID = "airtag_location"
        private const val NOTIFICATION_ID = 1001

        const val MOVING_INTERVAL_MS = 15_000L
        const val STATIONARY_INTERVAL_MS = 240_000L
        private const val MOVING_MIN_INTERVAL_MS = 10_000L
        private const val STATIONARY_MIN_INTERVAL_MS = 60_000L
        private const val MOVEMENT_THRESHOLD_METERS = 50.0
        private const val STILL_SAMPLES_TO_SLEEP = 3
        private const val FALLBACK_CHECK_MS = 15_000L

        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running.asStateFlow()

        private val _lastSampleText = MutableStateFlow("尚未收到定位")
        val lastSampleText: StateFlow<String> = _lastSampleText.asStateFlow()

        private val _diagnosticText = MutableStateFlow("")
        val diagnosticText: StateFlow<String> = _diagnosticText.asStateFlow()

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, LocationForegroundService::class.java),
            )
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, LocationForegroundService::class.java))
        }
    }

    private lateinit var fusedClient: FusedLocationProviderClient
    private var locationCallback: LocationCallback? = null

    private val locationManager: LocationManager by lazy {
        getSystemService(Context.LOCATION_SERVICE) as LocationManager
    }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val fallbackRunnable = Runnable { checkFallback() }
    private val gmsStatus by lazy {
        GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(this)
    }

    private var gpsListener: LocationListener? = null
    private var networkListener: LocationListener? = null
    private var usingDirectFallback = false
    private var fusedCallbacks = 0
    private var directCallbacks = 0
    private var lastLocationAt = 0L

    private var moving = false
    private var stillSamples = 0
    private var currentInterval = MOVING_INTERVAL_MS
    private var currentPriority: Int = Priority.PRIORITY_HIGH_ACCURACY
    private var lastLocation: Location? = null

    override fun onCreate() {
        super.onCreate()
        fusedClient = LocationServices.getFusedLocationProviderClient(this)
        createChannel()
        startForeground(NOTIFICATION_ID, buildNotification("轨迹采集中，点位仅存本地"))
        _running.value = true
        updateDiagnostic()
        requestUpdates()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        // 权限授予后再次 start，可立即恢复定位更新。
        if (hasLocationPermission() && locationCallback == null && !usingDirectFallback) {
            requestUpdates()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(fallbackRunnable)
        try {
            locationCallback?.let { fusedClient.removeLocationUpdates(it) }
        } catch (_: Exception) {
            // GMS 不可用时忽略
        }
        locationCallback = null
        stopDirectLocation()
        _running.value = false
        super.onDestroy()
    }

    private fun hasLocationPermission(): Boolean =
        ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission") // 已在方法开头显式检查定位权限
    private fun requestUpdates() {
        if (!hasLocationPermission()) {
            updateNotification("等待定位权限授予")
            updateDiagnostic()
            return
        }
        if (usingDirectFallback) {
            requestDirectUpdates()
            return
        }

        try {
            locationCallback?.let { fusedClient.removeLocationUpdates(it) }
        } catch (_: Exception) {
            // GMS 不可用时忽略
        }

        val request = LocationRequest.Builder(currentInterval)
            .setMinUpdateIntervalMillis(
                if (moving) MOVING_MIN_INTERVAL_MS else STATIONARY_MIN_INTERVAL_MS,
            )
            .setPriority(currentPriority)
            .setWaitForAccurateLocation(false)
            .build()

        val callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                result.lastLocation?.let { handleLocation(it, true) }
            }
        }
        locationCallback = callback
        try {
            fusedClient.requestLocationUpdates(request, callback, Looper.getMainLooper())
        } catch (e: Exception) {
            Log.w(TAG, "Fused 定位不可用，切换直接定位", e)
            usingDirectFallback = true
            locationCallback = null
            requestDirectUpdates()
            return
        }

        // 15s 内没有任何定位回调，就切到直接 GPS/网络定位。
        mainHandler.removeCallbacks(fallbackRunnable)
        mainHandler.postDelayed(fallbackRunnable, FALLBACK_CHECK_MS)
        updateDiagnostic()
    }

    private fun checkFallback() {
        if (!_running.value || usingDirectFallback) return
        if (SystemClock.elapsedRealtime() - lastLocationAt < FALLBACK_CHECK_MS) return
        Log.w(TAG, "Fused 15s 无回调，切换直接定位")
        usingDirectFallback = true
        try {
            locationCallback?.let { fusedClient.removeLocationUpdates(it) }
        } catch (_: Exception) {
            // GMS 不可用时忽略
        }
        locationCallback = null
        requestDirectUpdates()
    }

    @SuppressLint("MissingPermission") // 调用方已检查定位权限
    private fun requestDirectUpdates() {
        stopDirectLocation()
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                handleLocation(location, false)
            }
        }
        if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            try {
                locationManager.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    currentInterval,
                    0f,
                    listener,
                    Looper.getMainLooper(),
                )
                gpsListener = listener
            } catch (e: SecurityException) {
                Log.w(TAG, "GPS 需要精确定位权限", e)
            }
        }
        if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
            val networkCallback = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    handleLocation(location, false)
                }
            }
            try {
                locationManager.requestLocationUpdates(
                    LocationManager.NETWORK_PROVIDER,
                    currentInterval,
                    0f,
                    networkCallback,
                    Looper.getMainLooper(),
                )
                networkListener = networkCallback
            } catch (e: SecurityException) {
                Log.w(TAG, "网络定位权限不足", e)
            }
        }
        updateDiagnostic()
    }

    private fun stopDirectLocation() {
        gpsListener?.let { locationManager.removeUpdates(it) }
        networkListener?.let { locationManager.removeUpdates(it) }
        gpsListener = null
        networkListener = null
    }

    private fun updateDiagnostic() {
        val fineGranted = ActivityCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        val permission = if (fineGranted) {
            "精确"
        } else if (hasLocationPermission()) {
            "粗略"
        } else {
            "未授予"
        }
        val gms = if (gmsStatus == ConnectionResult.SUCCESS) "可用" else "不可用"
        val gps = if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) "GPS开" else "GPS关"
        val network =
            if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) "网络开" else "网络关"
        val source = if (usingDirectFallback) "直接定位" else "Fused"
        _diagnosticText.value =
            "权限:$permission · GMS:$gms · $gps/$network · 源:$source · " +
            "Fused回调:$fusedCallbacks · 直接回调:$directCallbacks"
    }

    private fun handleLocation(location: Location, fromFused: Boolean) {
        if (fromFused) fusedCallbacks++ else directCallbacks++
        lastLocationAt = SystemClock.elapsedRealtime()
        val previous = lastLocation
        val displacement = previous?.let {
            PointFilter.distanceMeters(
                it.latitude, it.longitude, location.latitude, location.longitude,
            )
        } ?: Double.MAX_VALUE

        // 移动/静止状态切换：移动中连续 3 次位移不足才降频，避免走路时误判为静止。
        if (moving) {
            if (displacement >= MOVEMENT_THRESHOLD_METERS) {
                stillSamples = 0
            } else {
                stillSamples++
                if (stillSamples >= STILL_SAMPLES_TO_SLEEP) setMotion(false)
            }
        } else if (displacement >= MOVEMENT_THRESHOLD_METERS) {
            setMotion(true)
        }
        lastLocation = location

        val sample = PointSample(
            lat = location.latitude,
            lng = location.longitude,
            alt = if (location.hasAltitude()) location.altitude else null,
            speed = if (location.hasSpeed()) location.speed else null,
            accuracy = location.accuracy,
            located = location.time,
            source = if (location.provider == LocationManager.GPS_PROVIDER) "gps" else "network",
        )

        lifecycleScope.launch {
            try {
                val accepted = (application as AirtagApp).pointStore.accept(sample)
                val text = if (accepted) {
                    String.format(
                        Locale.US,
                        "%.6f, %.6f · 精度 %.0fm",
                        location.latitude,
                        location.longitude,
                        location.accuracy,
                    )
                } else {
                    "点位已过滤（精度不足或重复）"
                }
                _lastSampleText.value = text
                updateNotification(text)
                updateDiagnostic()
            } catch (e: Exception) {
                Log.e(TAG, "点位入库失败", e)
            }
        }
    }

    private fun setMotion(isMoving: Boolean) {
        moving = isMoving
        stillSamples = 0
        currentInterval = if (isMoving) MOVING_INTERVAL_MS else STATIONARY_INTERVAL_MS
        currentPriority = if (isMoving) {
            Priority.PRIORITY_HIGH_ACCURACY
        } else {
            Priority.PRIORITY_BALANCED_POWER_ACCURACY
        }
        requestUpdates()
    }

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "后台轨迹采集",
            NotificationManager.IMPORTANCE_LOW,
        ).apply { description = "离线定位采集常驻通知" }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun buildNotification(text: String): android.app.Notification {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_map)
            .setContentTitle("轨迹采集中（离线缓存）")
            .setContentText(text)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun updateNotification(text: String) {
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification(text))
    }
}
