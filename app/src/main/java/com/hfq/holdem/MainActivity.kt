package com.hfq.holdem

import android.graphics.Color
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
    private val vm: GameViewModel by viewModels()
    private val mpVm: MultiplayerViewModel by viewModels()
    private val guestVm: GuestViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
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
                        )

                        MpPhase.HOST_WAITING, MpPhase.GUEST_WAITING -> MpWaitingScreen(
                            vm = mpVm,
                            onBack = { showMpHome = false },
                        )

                        MpPhase.LOBBY -> {
                            when {
                                // 单机对局：大厅点「开始牌局」后 engine 在本地跑，界面切牌桌。
                                vm.ui.screen == Screen.GAME -> TableScreen(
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
}
