package app.notibridge

import androidx.compose.runtime.saveable.SaverScope
import androidx.test.core.app.ApplicationProvider
import app.notibridge.core.CoreJson
import app.notibridge.core.EventKind
import app.notibridge.core.FilterWord
import app.notibridge.core.OtpPolicy
import app.notibridge.core.Rule
import app.notibridge.core.SimpleFilter
import app.notibridge.core.WordPlace
import app.notibridge.pipeline.RecentRing
import app.notibridge.pipeline.toCoreOrNull
import app.notibridge.storage.AppSelectionEntity
import app.notibridge.ui.FilterWordsSaver
import app.notibridge.ui.countRecent
import app.notibridge.ui.saveEasyRule
import app.notibridge.ui.toEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, sdk = [34])
class EasyRuleTest {
    private lateinit var app: TestApp
    private val dao get() = app.container.db.dao()
    private val rule = Rule(id = "easy-1", name = "Chat", scopePackages = listOf("com.easy.chat"))

    @Before
    fun setUp() = runBlocking {
        app = ApplicationProvider.getApplicationContext()
        dao.upsertApp(AppSelectionEntity("com.easy.chat", "Chat", enabled = true, role = "APP", addedAt = 1L))
        dao.upsertRule(rule.toEntity())
    }

    private suspend fun appIsOn() = dao.app("com.easy.chat")!!.enabled

    @Test
    fun savedWordsSurviveStorage() = runBlocking {
        val filter = SimpleFilter(
            only = listOf(FilterWord("입금")),
            except = listOf(FilterWord("광고", WordPlace.TITLE)),
        )
        saveEasyRule(app, rule.copy(match = filter.toMatch()))
        val stored = dao.rule(rule.id)!!.toCoreOrNull(CoreJson)!!
        assertEquals(filter, SimpleFilter.fromMatch(stored.match))
        assertTrue(appIsOn())
    }

    @Test
    fun wordsSurviveRotation() {
        val words = listOf(FilterWord("광고"), FilterWord("무료, 쿠폰", WordPlace.TITLE), FilterWord("x", WordPlace.BODY))
        val saved = with(FilterWordsSaver) { SaverScope { true }.save(words) }
        assertEquals(words, FilterWordsSaver.restore(saved!!))
    }

    @Test
    fun appSwitchFollowsItsRules() = runBlocking {
        saveEasyRule(app, rule.copy(enabled = false))
        assertFalse(appIsOn())
        saveEasyRule(app, rule.copy(enabled = true))
        assertTrue(appIsOn())

        dao.upsertRule(rule.copy(id = "easy-2").toEntity())
        saveEasyRule(app, rule.copy(enabled = false))
        assertTrue("another rule still sends this app", appIsOn())
    }

    @Test
    fun checkCountsOnlyThisAppAndSkipsDroppedCodes() = runBlocking {
        val ring = RecentRing()
        fun add(pkg: String, title: String, body: String) =
            ring.add(RecentRing.Sample(pkg, title, title, body, "", "", false, EventKind.APP))
        add("com.easy.chat", "엄마", "밥 먹자")
        add("com.easy.chat", "(광고) 세일", "쿠폰")
        add("com.easy.chat", "은행", "인증번호 482913 를 입력하세요")
        add("com.other", "x", "y")

        val noAds = rule.copy(enabled = false, match = SimpleFilter(except = listOf(FilterWord("광고"))).toMatch())
        assertEquals(2 to 3, countRecent(noAds, ring))
        assertEquals(1 to 3, countRecent(noAds.copy(otpPolicy = OtpPolicy.DROP), ring))
    }
}
