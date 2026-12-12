package com.youloge.airtag.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [LocationPoint::class], version = 2, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun locationDao(): LocationDao

    companion object {
        @Volatile
        private var instance: AppDatabase? = null

        /** v1 → v2：loc_time 改名为 located，保留已缓存点位。 */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `location_points_new` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`lat` REAL NOT NULL, `lng` REAL NOT NULL, " +
                        "`alt` REAL, `speed` REAL, `accuracy` REAL NOT NULL, " +
                        "`located` INTEGER NOT NULL, `source` TEXT NOT NULL, " +
                        "`uploaded` INTEGER NOT NULL)",
                )
                db.execSQL(
                    "INSERT INTO `location_points_new` " +
                        "(`id`, `lat`, `lng`, `alt`, `speed`, `accuracy`, `located`, `source`, `uploaded`) " +
                        "SELECT `id`, `lat`, `lng`, `alt`, `speed`, `accuracy`, `loc_time`, `source`, `uploaded` " +
                        "FROM `location_points`",
                )
                db.execSQL("DROP TABLE `location_points`")
                db.execSQL("ALTER TABLE `location_points_new` RENAME TO `location_points`")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_location_points_uploaded_located` " +
                        "ON `location_points` (`uploaded`, `located`)",
                )
            }
        }

        fun get(context: Context): AppDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                AppDatabase::class.java,
                "airtag.db",
            ).addMigrations(MIGRATION_1_2).build().also { instance = it }
        }
    }
}
