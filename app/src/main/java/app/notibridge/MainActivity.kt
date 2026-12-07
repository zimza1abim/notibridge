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
        AnimatedContent(
            targetState = screen,
            modifier = Modifier
                .fillMaxSize()
                .background(LocalNbColors.current.paper)
                .windowInsetsPadding(WindowInsets.systemBars)
                .imePadding(),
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
                Screen.Apps -> AppsScreen(onBack = popBack)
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
}
