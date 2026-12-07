package app.notibridge.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NormalizerTest {
    @Test
    fun bigTextWinsOverTextAndTicker() {
        val raw = sample(bigText = "long body", text = "short", ticker = "ticker")
        assertEquals("long body", Normalizer.extract(raw, null).single().body)
    }

    @Test
    fun fallsThroughTheBodyPriority() {
        val lines = sample(textLines = listOf("line one", "line two"))
        assertEquals("line one\nline two", Normalizer.extract(lines, null).single().body)
        val ticker = sample(ticker = "ticker only")
        assertEquals("ticker only", Normalizer.extract(ticker, null).single().body)
    }

    @Test
    fun groupSummaryIsDropped() {
        assertTrue(Normalizer.extract(sample(groupSummary = true, text = "summary"), null).isEmpty())
    }

    @Test
    fun conversationEmitsOnlyMessagesAfterTheWatermark() {
        val raw = sample(
            messaging = true,
            messages = listOf(
                RawMessage("Mom", "one", 1_000),
                RawMessage("Mom", "two", 2_000),
                RawMessage("Dad", "three", 3_000),
            ),
        )
        val first = Normalizer.extract(raw, null)
        assertEquals(listOf("one", "two", "three"), first.map { it.body })
        val mark = Normalizer.nextWatermark(null, raw.messages!!)
        val second = Normalizer.extract(
            raw.copy(
                messages = raw.messages + RawMessage("Mom", "four", 4_000) + RawMessage("Mom", "five", 5_000),
            ),
            mark,
        )
        assertEquals(listOf("four", "five"), second.map { it.body })
    }

    @Test
    fun hiddenOsCopyIsFlagged() {
        val raw = sample(text = "Sensitive notification content hidden")
        assertTrue(Normalizer.extract(raw, null).single().hiddenByOs)
    }

    private fun sample(
        bigText: String? = null,
        text: String? = null,
        textLines: List<String>? = null,
        ticker: String? = null,
        groupSummary: Boolean = false,
        messaging: Boolean = false,
        messages: List<RawMessage>? = null,
    ) = RawNotification(
        packageName = "configured.messaging",
        appLabel = "Messages",
        sbnKey = "0|configured.messaging|1|null|10",
        postTimeMs = 50_000,
        isGroupSummary = groupSummary,
        category = if (messaging) "msg" else null,
        channelId = "sms",
        title = "Mom",
        text = text,
        bigText = bigText,
        textLines = textLines,
        ticker = ticker,
        messages = messages,
        messagingStyle = messaging,
    )
}
