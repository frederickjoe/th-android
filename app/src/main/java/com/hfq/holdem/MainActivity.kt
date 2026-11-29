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
import androidx.compose.ui.Modifier
import com.hfq.holdem.ui.GameUi
import com.hfq.holdem.ui.HoldemColors
import com.hfq.holdem.ui.HoldemTheme
import com.hfq.holdem.ui.LobbyScreen
import com.hfq.holdem.ui.Screen
import com.hfq.holdem.ui.TableScreen

class MainActivity : ComponentActivity() {
    private val vm: GameViewModel by viewModels()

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
                    val ui: GameUi = vm.ui
                    if (ui.screen == Screen.LOBBY) {
                        LobbyScreen(initial = ui.config, onStart = vm::startGame)
                    } else {
                        TableScreen(
                            ui = ui,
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
