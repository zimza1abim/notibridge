package app.notibridge.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NormalizerP1Test {
    @Test
    fun ongoingForegroundProgressAndSilentUpdatesAreSkipped() {
        assertEquals("ongoing", Normalizer.skipReason(raw(isOngoing = true)))
        assertEquals("foreground_service", Normalizer.skipReason(raw(isForegroundService = true)))
        assertEquals("progress", Normalizer.skipReason(raw(hasProgress = true)))
        assertEquals("only_alert_once_update", Normalizer.skipReason(raw(onlyAlertOnce = true, isUpdate = true)))
        assertEquals(null, Normalizer.skipReason(raw(onlyAlertOnce = true, isUpdate = false)))

        assertTrue(Normalizer.extract(raw(isOngoing = true, text = "Playing music"), null).isEmpty())
        assertTrue(Normalizer.extract(raw(hasProgress = true, text = "Downloading 45%"), null).isEmpty())
    }

    @Test
    fun selfSentMessagesAreExcludedFromConversationExtraction() {
        val notif = raw(
            messaging = true,
            messages = listOf(
                RawMessage(sender = "Alice", text = "Where are you?", timeMs = 1_000L, isFromSelf = false),
                RawMessage(sender = "Me", text = "On my way!", timeMs = 2_000L, isFromSelf = true),
                RawMessage(sender = "Alice", text = "Great", timeMs = 3_000L, isFromSelf = false),
            ),
        )
        val extracted = Normalizer.extract(notif, null)
        assertEquals(listOf("Where are you?", "Great"), extracted.map { it.body })
    }

    @Test
    fun untimedRollingHistoryAndClearedNotificationDoNotDropNewMessages() {
        val firstBatch = raw(
            messaging = true,
            messages = listOf(
                RawMessage("Alice", "m1", 0L),
                RawMessage("Alice", "m2", 0L),
                RawMessage("Alice", "m3", 0L),
            ),
        )
        val mark1 = Normalizer.nextWatermark(null, firstBatch.messages!!, firstBatch)

        // Rolling window of fixed size 3: m1 dropped off, m4 arrived.
        val rolled = firstBatch.copy(
            messages = listOf(
                RawMessage("Alice", "m2", 0L),
                RawMessage("Alice", "m3", 0L),
                RawMessage("Alice", "m4", 0L),
            ),
        )
        assertEquals(listOf("m4"), Normalizer.extract(rolled, mark1).map { it.body })

        // Notification cleared and reposted with 1 new message (count shrank 3 -> 1).
        val shrunk = firstBatch.copy(messages = listOf(RawMessage("Alice", "m5", 0L)))
        assertEquals(listOf("m5"), Normalizer.extract(shrunk, mark1).map { it.body })
    }

    @Test
    fun minObservedAtMsExcludesHistoricalMessagesOnFirstObservation() {
        val notif = raw(
            messaging = true,
            messages = listOf(
                RawMessage("Alice", "yesterday", 10_000L),
                RawMessage("Alice", "old", 50_000L),
                RawMessage("Alice", "just arrived", 105_000L),
            ),
        )
        val extracted = Normalizer.extract(notif, watermark = null, minObservedAtMs = 100_000L)
        assertEquals(listOf("just arrived"), extracted.map { it.body })
    }

    @Test
    fun localizedOrFlaggedHiddenNotificationClearsBodyAndSetsFlag() {
        val koHidden = Normalizer.extract(raw(text = "민감한 알림 콘텐츠 숨겨짐"), null).single()
        assertTrue(koHidden.hiddenByOs)
        assertEquals("", koHidden.body)

        val flagHidden = Normalizer.extract(raw(text = "Some localized OS placeholder", contentHiddenByOs = true), null).single()
        assertTrue(flagHidden.hiddenByOs)
        assertEquals("", flagHidden.body)
    }

    private fun raw(
        text: String? = "hello",
        messaging: Boolean = false,
        messages: List<RawMessage>? = null,
        isOngoing: Boolean = false,
        isForegroundService: Boolean = false,
        hasProgress: Boolean = false,
        onlyAlertOnce: Boolean = false,
        isUpdate: Boolean = false,
        contentHiddenByOs: Boolean = false,
    ) = RawNotification(
        packageName = "com.example.chat",
        appLabel = "Chat",
        sbnKey = "0|com.example.chat|1|null|10",
        postTimeMs = 100_000L,
        isGroupSummary = false,
        category = if (messaging) "msg" else null,
        channelId = "chat",
        title = "Alice",
        text = text,
        bigText = null,
        textLines = null,
        ticker = null,
        messages = messages,
        messagingStyle = messaging,
        isOngoing = isOngoing,
        isForegroundService = isForegroundService,
        hasProgress = hasProgress,
        onlyAlertOnce = onlyAlertOnce,
        isUpdate = isUpdate,
        contentHiddenByOs = contentHiddenByOs,
    )
}
