package com.youloge.airtag.data

import com.youloge.airtag.location.FilterResult
import com.youloge.airtag.location.LastPoint
import com.youloge.airtag.location.PointFilter
import com.youloge.airtag.location.PointSample
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 点位入库入口：先按精度、距离、时间规则过滤，再写入 Room。
 * 用互斥锁保证定位回调并发时“上一条有效点”的判断仍然准确。
 */
class PointStore(private val dao: LocationDao) {
    private val writeLock = Mutex()

    val pendingCount: Flow<Int> get() = dao.pendingCount()
    val uploadedCount: Flow<Int> get() = dao.uploadedCount()

    /** 返回 true 表示点位被接受并入库。 */
    suspend fun accept(sample: PointSample): Boolean = writeLock.withLock {
        val last = dao.latest()?.let { LastPoint(it.lat, it.lng, it.located) }
        if (PointFilter.evaluate(sample, last) != FilterResult.ACCEPT) {
            return@withLock false
        }
        dao.insert(
            LocationPoint(
                lat = sample.lat,
                lng = sample.lng,
                alt = sample.alt,
                speed = sample.speed,
                accuracy = sample.accuracy,
                located = sample.located,
                source = sample.source,
            ),
        )
        true
    }
}
