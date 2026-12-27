package mk.ry.redollars

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import android.os.SystemClock
import dagger.hilt.android.AndroidEntryPoint
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import javax.inject.Inject
import mk.ry.redollars.bmo.BmoRenderer
import mk.ry.redollars.bmo.LocalBmoRenderer
import mk.ry.redollars.data.MessageRepository
import mk.ry.redollars.push.RedollarsMessagingService
import mk.ry.redollars.ui.chat.ChatScreen
import mk.ry.redollars.ui.chat.Lightbox
import mk.ry.redollars.ui.render.AudioPlayer
import mk.ry.redollars.ui.render.LocalAudioPlayer
import mk.ry.redollars.ui.render.LocalImageViewer
import mk.ry.redollars.ui.theme.RedollarsTheme

private const val SPLASH_MAX_HOLD_MS = 2500L

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var bmoRenderer: BmoRenderer
    @Inject lateinit var audioPlayer: AudioPlayer
    @Inject lateinit var repo: MessageRepository

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    // Flipped true once the chat's first content frame has rendered; gates splash dismissal.
    private var contentDrawn = false

    override fun onCreate(savedInstanceState: Bundle?) {
        // Must run before super.onCreate(): shows the branded splash during cold start,
        // then swaps to postSplashScreenTheme (Theme.Redollars) at the first frame.
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)

        // Hold the splash until the chat has actually drawn its first frame (set from
        // RedollarsApp below), so we go straight from the branded splash to content with
        // no blank window-background frames in between. Hard-capped so a stall can never
        // trap the user on the splash — after the cap we reveal whatever has rendered.
        val splashStart = SystemClock.uptimeMillis()
        splash.setKeepOnScreenCondition {
            !contentDrawn && SystemClock.uptimeMillis() - splashStart < SPLASH_MAX_HOLD_MS
        }

        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        consumeJumpIntent(intent)
        setContent { RedollarsApp(bmoRenderer, audioPlayer, onContentDrawn = { contentDrawn = true }) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        consumeJumpIntent(intent)
    }

    private fun consumeJumpIntent(intent: Intent?) {
        val id = intent?.getLongExtra(RedollarsMessagingService.EXTRA_JUMP_MESSAGE_ID, 0L) ?: 0L
        if (id > 0) {
            repo.pushJumpRequests.value = id
            intent?.removeExtra(RedollarsMessagingService.EXTRA_JUMP_MESSAGE_ID)
        }
    }
}

@Composable
private fun RedollarsApp(
    bmoRenderer: BmoRenderer,
    audioPlayer: AudioPlayer,
    onContentDrawn: () -> Unit = {},
) {
    val vm: ChatViewModel = hiltViewModel()
    val prefs by vm.displayPrefs.collectAsState()
    RedollarsTheme(monet = prefs.monet) {
        Surface(modifier = Modifier.fillMaxSize()) {
            LaunchedEffect(Unit) { vm.start() }

            var lightboxUrl by remember { mutableStateOf<String?>(null) }
            var pendingDownloadUrl by remember { mutableStateOf<String?>(null) }
            val context = LocalContext.current
            // Android 8/9 need WRITE_EXTERNAL_STORAGE before saving to the gallery; 10+
            // uses scoped MediaStore and never asks.
            val downloadLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission(),
            ) { granted ->
                pendingDownloadUrl?.let { url ->
                    if (granted) vm.downloadImage(url)
                    else Toast.makeText(context, "需要存储权限才能保存图片", Toast.LENGTH_SHORT).show()
                }
                pendingDownloadUrl = null
            }

            LaunchedEffect(Unit) {
                withFrameNanos { }
                onContentDrawn()
            }

            LifecycleStartEffect(Unit) {
                vm.setForeground(true)
                onStopOrDispose { vm.setForeground(false) }
            }

            CompositionLocalProvider(
                mk.ry.redollars.ui.common.LocalGlassEnabled provides prefs.liquidGlass,
                LocalImageViewer provides { url -> lightboxUrl = url },
                LocalBmoRenderer provides bmoRenderer,
                LocalAudioPlayer provides audioPlayer,
            ) {
                Box(Modifier.fillMaxSize()) {
                    if (!vm.showLogin) {
                        ChatScreen(
                            vm = vm,
                            displayPrefs = prefs,
                            onSend = { text ->
                                if (vm.editing != null) vm.submitEdit(text) else vm.send(text)
                            },
                            onOpenLogin = { vm.showLogin = true },
                        )
                    }

                    if (vm.showLogin && !vm.loginError) {
                        androidx.compose.runtime.key(vm.loginAttempt) {
                            mk.ry.redollars.ui.BangumiWebView(
                                oauthUrl = vm.oauthRequestUrl,
                                onFailure = { vm.loginError = true },
                                onResult = vm::onLoggedIn,
                                onLog = vm::externalLog,
                                onAuthToken = vm::onAuthToken,
                                onIgnoreList = vm::onIgnoreUsers,
                            )
                        }
                    }
                    if (vm.showLogin && vm.loginError) {
                        androidx.compose.material3.Text(
                            "登录页加载失败，请检查网络或系统 WebView。\n点左上角重试，或点右上角返回聊天。",
                            modifier = Modifier.align(Alignment.Center).padding(24.dp),
                        )
                    }
                    if (vm.showLogin && !vm.loginError) {
                        mk.ry.redollars.ui.LoginAuthHintCard(
                            hint = mk.ry.redollars.auth.LoginAuthPolicy.overlayHint(
                                loggedIn = vm.session != null,
                                stage = vm.authStage,
                                timedOut = vm.authTimedOut,
                                resumed = vm.authResumedFromLastRun,
                            ),
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .statusBarsPadding()
                                .padding(start = 60.dp, end = 60.dp, top = 6.dp),
                        )
                    }
                    var confirmCloseLogin by remember(vm.showLogin) { mutableStateOf(false) }
                    if (confirmCloseLogin && vm.showLogin) {
                        mk.ry.redollars.ui.common.GlassAlert(
                            sampleChat = false,
                            onDismissRequest = { confirmCloseLogin = false },
                            title = { androidx.compose.material3.Text("组件授权还没完成") },
                            text = {
                                androidx.compose.material3.Text(
                                    "现在关闭的话，暂时无法编辑和接收推送。" +
                                        "之后可以在主界面顶部点「继续授权」完成。确定关闭吗？",
                                )
                            },
                            confirmButton = {
                                androidx.compose.material3.TextButton(onClick = { confirmCloseLogin = false }) {
                                    androidx.compose.material3.Text("继续等待")
                                }
                            },
                            dismissButton = {
                                androidx.compose.material3.TextButton(onClick = {
                                    confirmCloseLogin = false
                                    vm.dismissLogin()
                                }) { androidx.compose.material3.Text("仍然关闭") }
                            },
                        )
                    }
                    androidx.activity.compose.BackHandler(enabled = vm.showLogin && !confirmCloseLogin) {
                        if (mk.ry.redollars.auth.LoginAuthPolicy.confirmClose(vm.session != null, vm.authStage)) {
                            confirmCloseLogin = true
                        } else {
                            vm.dismissLogin()
                        }
                    }
                    if (vm.showLogin) {
                        FilledTonalIconButton(
                            onClick = vm::retryAuth,
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .statusBarsPadding()
                                .padding(8.dp),
                        ) {
                            Icon(Icons.Filled.Refresh, contentDescription = "刷新登录页")
                        }
                        FilledTonalIconButton(
                            onClick = {
                                if (mk.ry.redollars.auth.LoginAuthPolicy.confirmClose(vm.session != null, vm.authStage)) {
                                    confirmCloseLogin = true
                                } else {
                                    vm.dismissLogin()
                                }
                            },
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .statusBarsPadding()
                                .padding(8.dp),
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = "Close login")
                        }
                    }
                }
            }

            lightboxUrl?.let { url ->
                Lightbox(
                    url = url,
                    onDismiss = { lightboxUrl = null },
                    onSaveSticker = { vm.addFavorite(url) },
                    onDownload = {
                        if (Build.VERSION.SDK_INT <= 28 &&
                            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
                            PackageManager.PERMISSION_GRANTED
                        ) {
                            pendingDownloadUrl = url
                            downloadLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        } else {
                            vm.downloadImage(url)
                        }
                    },
                )
            }
        }
    }
}
