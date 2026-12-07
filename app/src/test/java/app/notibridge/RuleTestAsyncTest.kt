package app.notibridge

import app.notibridge.core.Condition
import app.notibridge.core.EventKind
import app.notibridge.core.Field
import app.notibridge.core.MatchExpr
import app.notibridge.core.MatchGroup
import app.notibridge.core.Op
import app.notibridge.core.Rule
import app.notibridge.core.ScopeKind
import app.notibridge.pipeline.RecentRing
import app.notibridge.ui.evaluateRuleAgainstRecent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class RuleTestAsyncTest {
    @Test
    fun evaluatesRecentRingOffCallerThreadAndCountsMatches() = runBlocking {
        val ring = RecentRing()
        repeat(200) { i ->
            ring.add(
                RecentRing.Sample(
                    packageName = "com.example.chat",
                    title = "Chat",
                    sender = "Alice",
                    body = if (i % 4 == 0) "order #$i shipped" else "hello $i",
                    category = "msg",
                    channelId = "chat",
                    isConversation = true,
                    kind = EventKind.APP,
                ),
            )
        }
        val rule = Rule(
            id = "r1",
            name = "Shipped",
            scopeKind = ScopeKind.APP,
            scopePackages = listOf("com.example.chat"),
            match = MatchExpr(
                any = listOf(MatchGroup(listOf(Condition(Field.BODY, Op.REGEX, "order #\\d+ shipped")))),
            ),
            destinationId = "d1",
        )
        val callerThread = Thread.currentThread().name
        val workerThread = AtomicReference<String>()

        val hits = evaluateRuleAgainstRecent(
            draft = rule,
            recent = ring,
            nowMs = 1_000L,
            onEvaluateSample = { workerThread.compareAndSet(null, Thread.currentThread().name) },
        )

        assertEquals(50, hits)
        assertNotEquals("Rule test must not run on caller/main thread", callerThread, workerThread.get())
    }

    @Test
    fun cancellationStopsRuleTestPromptly() = runBlocking {
        val ring = RecentRing()
        repeat(50) { i ->
            ring.add(
                RecentRing.Sample(
                    packageName = "com.example.chat",
                    title = "Chat",
                    sender = "Alice",
                    body = "a".repeat(40) + "!",
                    category = "msg",
                    channelId = "chat",
                    isConversation = true,
                    kind = EventKind.APP,
                ),
            )
        }
        val rule = Rule(
            id = "r-slow",
            name = "Slow",
            scopeKind = ScopeKind.APP,
            scopePackages = listOf("com.example.chat"),
            match = MatchExpr(
                any = listOf(MatchGroup(listOf(Condition(Field.BODY, Op.REGEX, "(a|aa){1,40}b")))),
            ),
            destinationId = "d1",
        )
        val started = CountDownLatch(1)
        val job = async(Dispatchers.Default) {
            evaluateRuleAgainstRecent(
                draft = rule,
                recent = ring,
                nowMs = 1_000L,
                onEvaluateSample = { started.countDown() },
            )
        }
        assertTrue(started.await(2, TimeUnit.SECONDS))
        job.cancel()
        var cancelled = false
        try {
            job.await()
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue("Expected CancellationException when rule test is cancelled", cancelled)
    }
}
