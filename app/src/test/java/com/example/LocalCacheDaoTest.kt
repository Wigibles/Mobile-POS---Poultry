package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.CachedCollectionEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Validates the new Room v5 schema and the read-cache DAO against a real SQLite database. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocalCacheDaoTest {

    @Test
    fun cachedCollectionRoundTripsAndClears() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.pendingTransactionDao()
            assertNull(dao.getCachedCollection("v1:products"))

            dao.putCachedCollection(CachedCollectionEntity("v1:products", "[{\"id\":1}]", 111L))
            assertEquals("[{\"id\":1}]", dao.getCachedCollection("v1:products")?.payload)
            assertEquals(111L, dao.getCachedCollection("v1:products")?.updatedAt)

            // REPLACE on the same key (a newer snapshot).
            dao.putCachedCollection(CachedCollectionEntity("v1:products", "[]", 222L))
            assertEquals("[]", dao.getCachedCollection("v1:products")?.payload)

            dao.clearCachedCollections()
            assertNull(dao.getCachedCollection("v1:products"))
        } finally {
            db.close()
        }
    }
}
