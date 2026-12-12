package com.youloge.airtag.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "location_points",
    indices = [Index(value = ["uploaded", "located"])],
)
data class LocationPoint(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    val lat: Double,
    val lng: Double,
    val alt: Double? = null,
    val speed: Float? = null,
    val accuracy: Float,

    @ColumnInfo(name = "located")
    val located: Long,

    /** gps / network */
    val source: String,

    /** 0=待上传，1=上传成功 */
    val uploaded: Int = 0,
)
