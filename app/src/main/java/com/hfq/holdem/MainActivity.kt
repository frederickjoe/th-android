package com.hfq.holdem

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.hfq.holdem.R
import com.hfq.holdem.engine.Action
import com.hfq.holdem.i18n.AppLocale
import com.hfq.holdem.i18n.TextStore
import com.hfq.holdem.net.MpPhase
import com.hfq.holdem.ui.GameUi
import com.hfq.holdem.ui.HoldemColors
import com.hfq.holdem.ui.HoldemTheme
import com.hfq.holdem.ui.LobbyScreen
import com.hfq.holdem.ui.MpWaitingScreen
import com.hfq.holdem.ui.MultiplayerHomeScreen
import com.hfq.holdem.ui.Screen
import com.hfq.holdem.ui.TableScreen

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        val localized = AppLocale.wrap(newBase)
        TextStore.install(localized.resources)
        super.attachBaseContext(localized)
    }

    private val vm: GameViewModel by viewModels()
    private val mpVm: MultiplayerViewModel by viewModels()
    private val guestVm: GuestViewModel by viewModels()

    /**
     * 调试自动化钩子（仅 debug 包生效）：adb 无法注入点击的设备（如 HyperOS 拦截
     * INJECT_EVENTS）上，用广播代替触屏操作驱动客人端出牌/发言/离开。
     */
    private val debugReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                "com.hfq.holdem.DEBUG_GUEST_ACT" -> {
                    val action = when (intent.getStringExtra("act")) {
                        "fold" -> Action.Fold
                        "check" -> Action.Check
                        "call" -> Action.Call
                        "raise" -> Action.Raise(intent.getIntExtra("to", 0))
                        else -> return
                    }
                    guestVm.act(action)
                }
                "com.hfq.holdem.DEBUG_GUEST_NEXT" -> guestVm.nextHand()
                "com.hfq.holdem.DEBUG_GUEST_POKE" -> guestVm.pokeBot(intent.getIntExtra("seat", 1))
                "com.hfq.holdem.DEBUG_GUEST_SPEAK" -> guestVm.speak(intent.getStringExtra("text").orEmpty())
                "com.hfq.holdem.DEBUG_GUEST_LEAVE" -> guestVm.leave()
                "com.hfq.holdem.DEBUG_HOST_SPEAK" -> vm.speak(intent.getStringExtra("text").orEmpty())
            }
        }
    }

    private val isDebug: Boolean by lazy {
        (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // 三个 VM 立即创建：GuestViewModel/GameViewModel 都在 init 里把回调桥挂到 Mp 单例，
        // 懒加载会让首条联机消息（welcome/start/state）在桥挂上之前到达而被丢弃。
        guestVm.ensureBridge()
        vm.registerAsHostBridge()
        val autoJoin = intent?.getBooleanExtra("debug_auto_join", false) == true
        if (isDebug) {
            val filter = IntentFilter().apply {
                addAction("com.hfq.holdem.DEBUG_GUEST_ACT")
                addAction("com.hfq.holdem.DEBUG_GUEST_NEXT")
                addAction("com.hfq.holdem.DEBUG_GUEST_POKE")
                addAction("com.hfq.holdem.DEBUG_GUEST_SPEAK")
                addAction("com.hfq.holdem.DEBUG_GUEST_LEAVE")
                addAction("com.hfq.holdem.DEBUG_HOST_SPEAK")
            }
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(debugReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                registerReceiver(debugReceiver, filter)
            }
        }
        setContent {
            HoldemTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = HoldemColors.Background,
                ) {
                    val mpPhase by mpVm.phase.collectAsState()
                    var showMpHome by rememberSaveable { mutableStateOf(false) }

                    // 房主桥尽早挂上（幂等）：任何时候房主点「开始牌局」，引擎都能点火。
                    LaunchedEffect(Unit) {
                        vm.registerAsHostBridge()
                    }
                    // 调试自动加入：扫描并加入第一个可用房间，全程免点击。
                    LaunchedEffect(Unit) {
                        if (isDebug && autoJoin) {
                            showMpHome = true
                            mpVm.debugAutoJoin()
                        }
                    }
                    LaunchedEffect(mpPhase) {
                        if (mpPhase != MpPhase.LOBBY) showMpHome = false
                    }

                    when (mpPhase) {
                        MpPhase.HOST_GAME -> TableScreen(
                            ui = vm.ui,
                            onAction = vm::act,
                            onNextHand = vm::nextHandNow,
                            onContinueSpectating = vm::continueSpectating,
                            onLeave = vm::leaveToLobby,
                            onRestart = vm::restart,
                            onRebuy = vm::rebuy,
                            onBotTalk = vm::requestBotTalk,
                            onSpeak = vm::speak,
                            onRewind = vm::rewindToTimePoint,
                            leaveHint = getString(R.string.main_leave_host_hint),
                        )

                        MpPhase.GUEST_GAME -> TableScreen(
                            ui = guestVm.ui,
                            onAction = guestVm::act,
                            onNextHand = guestVm::nextHand,
                            onContinueSpectating = {},
                            onLeave = guestVm::leave,
                            onRestart = {},
                            onRebuy = {},
                            onBotTalk = guestVm::pokeBot,
                            onSpeak = guestVm::speak,
                            onRewind = {},
                            leaveHint = getString(R.string.main_leave_guest_hint),
                        )

                        MpPhase.HOST_WAITING, MpPhase.GUEST_WAITING -> MpWaitingScreen(
                            vm = mpVm,
                            onBack = { showMpHome = false },
                        )

                        MpPhase.LOBBY -> {
                            when {
                                // 单机对局：大厅点「开始牌局」后 engine 在本地跑，界面切牌桌。
                                // 多一个 players 非空判断：任何残留的「空牌桌」状态都不展示。
                                vm.ui.screen == Screen.GAME && vm.ui.players.isNotEmpty() -> TableScreen(
                                    ui = vm.ui,
                                    onAction = vm::act,
                                    onNextHand = vm::nextHandNow,
                                    onContinueSpectating = vm::continueSpectating,
                                    onLeave = vm::leaveToLobby,
                                    onRestart = vm::restart,
                                    onRebuy = vm::rebuy,
                                    onBotTalk = vm::requestBotTalk,
                                    onSpeak = vm::speak,
                                    onRewind = vm::rewindToTimePoint,
                                )

                                showMpHome -> MultiplayerHomeScreen(
                                    vm = mpVm,
                                    onBack = { showMpHome = false },
                                )

                                else -> LobbyScreen(
                                    initial = vm.ui.config,
                                    onStart = vm::startGame,
                                    onMultiplayer = { showMpHome = true },
                                    career = vm.ui.career,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        vm.persistNow()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isDebug) runCatching { unregisterReceiver(debugReceiver) }
    }
}
