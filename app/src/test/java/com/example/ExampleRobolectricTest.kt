package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.VnixDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `read string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("VNIX Clipador", appName)
    }

    @Test
    fun `room migration 1 to 2 adds layoutMode and splitJson preserving clips`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_test_vnix.db"
        context.deleteDatabase(dbName)

        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS clips (
                                id TEXT NOT NULL PRIMARY KEY,
                                videoId TEXT NOT NULL,
                                title TEXT NOT NULL,
                                origin TEXT NOT NULL,
                                startSec REAL NOT NULL,
                                endSec REAL NOT NULL
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            "INSERT INTO clips (id, videoId, title, origin, startSec, endSec) VALUES ('c1', 'v1', 'Clip Antigo', 'manual', 1.0, 10.0)"
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )

        val db = helper.writableDatabase
        VnixDatabase.MIGRATION_1_2.migrate(db)

        val cursor = db.query("SELECT id, title, layoutMode, splitJson FROM clips WHERE id = 'c1'")
        cursor.use {
            assertEquals(true, it.moveToFirst())
            assertEquals("Clip Antigo", it.getString(1))
            assertEquals("normal", it.getString(2))
            assertNull(it.getString(3))
        }
        helper.close()
        SQLiteDatabase.deleteDatabase(context.getDatabasePath(dbName))
    }
}
