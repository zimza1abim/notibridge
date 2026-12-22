package app.notibridge

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.runtime.CompositionLocalProvider
import app.notibridge.ui.LocalTabRoot
import app.notibridge.ui.NbBottomBar
import app.notibridge.ui.Tab
import app.notibridge.ui.tab
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import app.notibridge.theme.LocalNbColors
import app.notibridge.theme.NotiTheme
import app.notibridge.ui.ActivityDetailScreen
import app.notibridge.ui.ActivityScreen
import app.notibridge.ui.AppsScreen
import app.notibridge.ui.DestinationEditScreen
import app.notibridge.ui.DestinationsScreen
import app.notibridge.ui.DiagnosticsScreen
import app.notibridge.ui.HomeScreen
import app.notibridge.ui.LicenseScreen
import app.notibridge.ui.MotionTokens
import app.notibridge.ui.OnboardingScreen
import app.notibridge.ui.RuleEditScreen
import app.notibridge.ui.RulesScreen
import app.notibridge.ui.Screen
import app.notibridge.ui.ScreenStackSaver
import app.notibridge.ui.SecureFlag
import app.notibridge.ui.SettingsScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { BridgeRoot() }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BridgeRoot() {
    val context = LocalContext.current
    val view = LocalView.current
    val app = context.applicationContext as NotiBridgeApp
    val settingsState by app.container.settings.flow.collectAsState(initial = null)
    val systemDark = isSystemInDarkTheme()
    val effectiveTheme = settingsState?.theme ?: app.container.settings.current().theme
    val dark = when (effectiveTheme) {
        "light" -> false
        "dark" -> true
        else -> systemDark
    }
    val reduceMotion = remember {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
    SideEffect {
        val window = (view.context as ComponentActivity).window
        val controller = WindowCompat.getInsetsController(window, view)
        controller.isAppearanceLightStatusBars = !dark
        controller.isAppearanceLightNavigationBars = !dark
    }
    NotiTheme(dark) {
        val settings = settingsState
        if (settings == null) {
            Box(Modifier.fillMaxSize().background(LocalNbColors.current.paper))
            return@NotiTheme
        }
        val stack = rememberSaveable(saver = ScreenStackSaver) {
            mutableStateListOf<Screen>(if (settings.onboardingDone) Screen.Home else Screen.Onboarding)
        }
        val screen = stack.lastOrNull() ?: Screen.Home
        val popBack: () -> Unit = {
            if (stack.size > 1) stack.removeAt(stack.lastIndex)
        }
        BackHandler(enabled = stack.size > 1, onBack = popBack)

        val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
        LaunchedEffect(screen) {
            if (screen == Screen.Home &&
                Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        SecureFlag(screen.requiresSecureFlag())
        val imeVisible = WindowInsets.isImeVisible
        val selectedTab = screen.tab()
        Column(
            Modifier
                .fillMaxSize()
                .background(LocalNbColors.current.paper)
                .windowInsetsPadding(WindowInsets.systemBars)
                .imePadding(),
        ) {
        AnimatedContent(
            targetState = screen,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            transitionSpec = {
                if (reduceMotion) {
                    fadeIn(tween(MotionTokens.FADE)) togetherWith fadeOut(tween(MotionTokens.FADE))
                } else {
                    (fadeIn(tween(MotionTokens.ENTER, easing = MotionTokens.enterEasing)) +
                        slideInVertically(tween(MotionTokens.ENTER, easing = MotionTokens.enterEasing)) { it / 12 })
                        .togetherWith(
                            fadeOut(tween(MotionTokens.EXIT, easing = MotionTokens.exitEasing)) +
                                slideOutVertically(tween(MotionTokens.EXIT, easing = MotionTokens.exitEasing)) { it / 12 },
                        )
                }
            },
            label = "screen",
        ) { current ->
            CompositionLocalProvider(LocalTabRoot provides (current.tab() != null && current != Screen.Home)) {
            when (current) {
                Screen.Onboarding -> OnboardingScreen(
                    onFinished = { stack.clear(); stack.add(Screen.Home) },
                )
                Screen.Home -> HomeScreen { stack.add(it) }
                Screen.Activity -> ActivityScreen(
                    onBack = popBack,
                    onOpen = { stack.add(Screen.ActivityDetail(it)) },
                )
                is Screen.ActivityDetail -> ActivityDetailScreen(current.id, onBack = popBack)
                Screen.Apps -> AppsScreen(
                    onBack = popBack,
                    onOpenRule = { stack.add(if (it == null) Screen.Rules else Screen.RuleEdit(it)) },
                )
                Screen.Rules -> RulesScreen(
                    onBack = popBack,
                    onEdit = { stack.add(Screen.RuleEdit(it)) },
                )
                is Screen.RuleEdit -> RuleEditScreen(current.id, onBack = popBack)
                Screen.Destinations -> DestinationsScreen(
                    onBack = popBack,
                    onEdit = { stack.add(Screen.DestinationEdit(it)) },
                )
                is Screen.DestinationEdit -> DestinationEditScreen(current.id, onBack = popBack)
                Screen.Settings -> SettingsScreen(
                    onBack = popBack,
                    onOpen = { stack.add(it) },
                )
                Screen.Diagnostics -> DiagnosticsScreen(onBack = popBack, onOpen = { stack.add(it) })
                Screen.License -> LicenseScreen(onBack = popBack)
            }
            }
        }
        if (selectedTab != null && !imeVisible) {
            NbBottomBar(
                selected = selectedTab,
                onSelect = { tab ->
                    val target = when (tab) {
                        Tab.Home -> Screen.Home
                        Tab.Activity -> Screen.Activity
                        Tab.Apps -> Screen.Apps
                        Tab.Settings -> Screen.Settings
                    }
                    if (target != screen) {
                        stack.clear()
                        stack.add(Screen.Home)
                        if (target != Screen.Home) stack.add(target)
                    }
                },
            )
        }
        }
    }
}
