package app.notibridge

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.compose.foundation.isSystemInDarkTheme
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
    val settings by app.container.settings.flow.collectAsState(app.container.settings.current())
    val systemDark = isSystemInDarkTheme()
    val dark = when (settings.theme) {
        "light" -> false
        "system" -> systemDark
        else -> true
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
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    NotiTheme(dark) {
        val stack = remember {
            mutableStateListOf<Screen>(if (settings.onboardingDone) Screen.Home else Screen.Onboarding)
        }
        val screen = stack.last()
        val secure = screen is Screen.Activity || screen is Screen.ActivityDetail || screen is Screen.RuleEdit
        SecureFlag(secure)
        AnimatedContent(
            targetState = screen,
            modifier = Modifier.windowInsetsPadding(WindowInsets.systemBars),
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
                Screen.Activity -> ActivityScreen { stack.add(Screen.ActivityDetail(it)) }
                is Screen.ActivityDetail -> ActivityDetailScreen(current.id) { stack.removeLastOrNull() }
                Screen.Apps -> AppsScreen { stack.removeLastOrNull() }
                Screen.Rules -> RulesScreen(
                    onBack = { stack.removeLastOrNull() },
                    onEdit = { stack.add(Screen.RuleEdit(it)) },
                )
                is Screen.RuleEdit -> RuleEditScreen(current.id) { stack.removeLastOrNull() }
                Screen.Destinations -> DestinationsScreen(
                    onBack = { stack.removeLastOrNull() },
                    onEdit = { stack.add(Screen.DestinationEdit(it)) },
                )
                is Screen.DestinationEdit -> DestinationEditScreen(current.id) { stack.removeLastOrNull() }
                Screen.Settings -> SettingsScreen(
                    onBack = { stack.removeLastOrNull() },
                    onOpen = { stack.add(it) },
                )
                Screen.Diagnostics -> DiagnosticsScreen(onBack = { stack.removeLastOrNull() }, onOpen = { stack.add(it) })
                Screen.License -> LicenseScreen { stack.removeLastOrNull() }
            }
        }
    }
}
