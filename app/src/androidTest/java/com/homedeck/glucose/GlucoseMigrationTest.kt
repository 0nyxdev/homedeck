package com.homedeck.glucose

import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * MIGRATION_1_2 against a hand-built v1 table. MigrationTestHelper needs exported schema JSON,
 * which HomeDeckDatabase does not produce yet (exportSchema = false), so this applies the
 * migration directly and checks the rows and the new composite key.
 */
@RunWith(AndroidJUnit4::class)
class GlucoseMigrationTest {
    private lateinit var helper: SupportSQLiteOpenHelper

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(DB)
        helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(DB)
                .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE glucose (timestamp INTEGER NOT NULL, mgdl REAL NOT NULL, trend TEXT, PRIMARY KEY(timestamp))")
                    }
                    override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
    }

    @After
    fun tearDown() {
        helper.close()
        InstrumentationRegistry.getInstrumentation().targetContext.deleteDatabase(DB)
    }

    @Test
    fun migrationKeepsRowsAndAddsSourceKey() {
        val db = helper.writableDatabase
        db.execSQL("INSERT INTO glucose (timestamp, mgdl, trend) VALUES (1000, 96.0, 'FLAT'), (2000, 120.5, NULL)")

        HomeDeckDatabase.MIGRATION_1_2.migrate(db)

        db.query("SELECT timestamp, mgdl, trend, source, connectionId, receivedAt FROM glucose ORDER BY timestamp").use { c ->
            assertEquals(2, c.count)
            c.moveToNext()
            assertEquals(1000L, c.getLong(0))
            assertEquals(96.0, c.getDouble(1), 0.0)
            assertEquals("FLAT", c.getString(2))
            assertEquals(ReadingSource.LIBRE_LINK_UP.name, c.getString(3))
            assertTrue(c.isNull(4) && c.isNull(5))
            c.moveToNext()
            assertTrue(c.isNull(2))
        }

        // New key is (timestamp, source): a demo row may share a timestamp with a real one.
        db.execSQL("INSERT INTO glucose (timestamp, mgdl, source) VALUES (1000, 50.0, '${ReadingSource.DEMO.name}')")
        db.query("SELECT COUNT(*) FROM glucose WHERE timestamp = 1000").use { c ->
            c.moveToFirst()
            assertEquals(2, c.getInt(0))
        }
    }

    private companion object {
        const val DB = "migration-1-2-test.db"
    }
}
