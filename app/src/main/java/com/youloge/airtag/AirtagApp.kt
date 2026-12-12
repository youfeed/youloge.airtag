package com.youloge.airtag

import android.app.Application
import com.youloge.airtag.data.AppDatabase
import com.youloge.airtag.data.PointStore
import com.youloge.airtag.network.NetworkMonitor
import com.youloge.airtag.network.UploadRepository

class AirtagApp : Application() {
    private val database: AppDatabase by lazy { AppDatabase.get(this) }
    val pointStore: PointStore by lazy { PointStore(database.locationDao()) }
    val networkMonitor: NetworkMonitor by lazy { NetworkMonitor(this) }
    val uploadRepository: UploadRepository by lazy {
        UploadRepository(database.locationDao(), networkMonitor)
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        uploadRepository.start()
    }

    companion object {
        lateinit var instance: AirtagApp
            private set
    }
}
