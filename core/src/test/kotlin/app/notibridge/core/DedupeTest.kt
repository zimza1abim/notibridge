package app.notibridge.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.sql.DriverManager
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class DedupeTest {
    @Test
    fun sameMessageInTheSameBucketCollides() {
        val a = Dedupe.key("pkg", "conv", "Mom", "  see   you  ", 1_000)
        val b = Dedupe.key("pkg", "conv", "Mom", "see you", 29_000)
        assertEquals(a, b)
    }

    @Test
    fun differentSenderDoesNotCollide() {
        val a = Dedupe.key("pkg", "conv", "Mom", "Yes", 1_000)
        val b = Dedupe.key("pkg", "conv", "Dad", "Yes", 1_000)
        assertNotEquals(a, b)
    }

    @Test
    fun bucketBoundarySplits() {
        assertEquals(0L, Dedupe.bucket(0))
        assertEquals(0L, Dedupe.bucket(29_999))
        assertEquals(1L, Dedupe.bucket(30_000))
        val a = Dedupe.key("pkg", "conv", "Mom", "Yes", 29_999)
        val b = Dedupe.key("pkg", "conv", "Mom", "Yes", 30_000)
        assertNotEquals(a, b)
    }

    @Test
    fun packageAndConversationArePartOfTheKey() {
        val base = Dedupe.key("pkg", "conv", "Mom", "Yes", 1_000)
        assertNotEquals(base, Dedupe.key("other", "conv", "Mom", "Yes", 1_000))
        assertNotEquals(base, Dedupe.key("pkg", "other", "Mom", "Yes", 1_000))
    }

    @Test
    fun fiftyThreadsInsertingTheSameKeyLandOnce() {
        Class.forName("org.sqlite.JDBC")
        val file = Files.createTempFile("notibridge-dedupe", ".db")
        DriverManager.getConnection("jdbc:sqlite:$file").use { connection ->
            connection.createStatement().execute(
                "CREATE TABLE event (dedupe_key TEXT NOT NULL UNIQUE)",
            )
        }
        val key = Dedupe.key("pkg", "conv", "Mom", "same text", 10_000)
        val inserted = AtomicInteger()
        val ready = CountDownLatch(50)
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(50)
        repeat(50) {
            pool.submit {
                ready.countDown()
                start.await()
                DriverManager.getConnection("jdbc:sqlite:$file").use { connection ->
                    connection.createStatement().execute("PRAGMA busy_timeout=5000")
                    connection.prepareStatement("INSERT OR IGNORE INTO event(dedupe_key) VALUES (?)").use { statement ->
                        statement.setString(1, key)
                        if (statement.executeUpdate() == 1) inserted.incrementAndGet()
                    }
                }
            }
        }
        assertTrue(ready.await(5, TimeUnit.SECONDS))
        start.countDown()
        pool.shutdown()
        assertTrue(pool.awaitTermination(15, TimeUnit.SECONDS))
        assertEquals(1, inserted.get())
        file.toFile().delete()
    }

    @Test
    fun fiftyDistinctKeysAllInsert() {
        Class.forName("org.sqlite.JDBC")
        val file = Files.createTempFile("notibridge-dedupe-many", ".db")
        DriverManager.getConnection("jdbc:sqlite:$file").use { connection ->
            connection.createStatement().execute(
                "CREATE TABLE event (dedupe_key TEXT NOT NULL UNIQUE)",
            )
        }
        val inserted = AtomicInteger()
        val pool = Executors.newFixedThreadPool(50)
        val done = CountDownLatch(50)
        repeat(50) { index ->
            pool.submit {
                val key = Dedupe.key("pkg", "conv", "person$index", "Yes", 10_000)
                DriverManager.getConnection("jdbc:sqlite:$file").use { connection ->
                    connection.createStatement().execute("PRAGMA busy_timeout=5000")
                    connection.prepareStatement("INSERT OR IGNORE INTO event(dedupe_key) VALUES (?)").use { statement ->
                        statement.setString(1, key)
                        if (statement.executeUpdate() == 1) inserted.incrementAndGet()
                    }
                }
                done.countDown()
            }
        }
        assertTrue(done.await(15, TimeUnit.SECONDS))
        pool.shutdown()
        assertEquals(50, inserted.get())
        file.toFile().delete()
    }
}
