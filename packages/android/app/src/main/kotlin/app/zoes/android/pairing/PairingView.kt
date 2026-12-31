package app.zoes.android.pairing

import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextStyle
import app.zoes.android.design.rememberHaptics
import app.zoes.android.shell.StackHost
import app.zoes.android.shell.rememberScreenStates
import app.zoes.client.PairingLink
import app.zoes.client.PairingResult
import app.zoes.stores.AppModel
import app.zoes.stores.PairingFlow
import app.zoes.stores.PairingPhase
import app.zoes.stores.PairingStep
import kotlinx.coroutines.launch

/**
 * Pairs this phone with a machine: scan its code, paste its link or type its code, then confirm. `link` opens straight at
 * the confirm screen; `knownHost` at the code entry, for a machine that removed this phone. `intro` starts at the
 * onboarding pages rather than the welcome.
 */
@Composable
fun PairingView(app: AppModel, link: String?, knownHost: String?, intro: Boolean, onPaired: () -> Unit) {
    var flow by rememberSaveable(stateSaver = FlowSaver) { mutableStateOf(PairingFlow.start(link, knownHost)) }
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    fun go(path: List<PairingStep>) {
        flow = flow.copy(path = path)
    }
    fun open(text: String) = flow.open(text)?.also { flow = it } != null
    fun pair(target: PairingLink) {
        if (flow.phase == PairingPhase.Pairing) return
        flow = flow.copy(phase = PairingPhase.Pairing)
        scope.launch {
            when (val result = app.pair(target)) {
                is PairingResult.Paired -> {
                    flow = flow.copy(phase = PairingPhase.Paired)
                    haptics.success()
                    onPaired()
                }
                is PairingResult.Refused -> {
                    flow = flow.copy(phase = PairingPhase.Failed(result.why))
                    haptics.warning()
                }
            }
        }
    }

    // Null is the screen the flow starts on, under whatever was pushed.
    val screens = listOf<PairingStep?>(null) + flow.path
    val saved = rememberScreenStates(screens.map { it.toString() })
    // Material's body style would track and space every `Text` here that sets only a size.
    CompositionLocalProvider(LocalTextStyle provides TextStyle.Default) {
        StackHost(screens, onBack = { go(flow.path.dropLast(1)) }, key = { it.toString() }) { step ->
            saved.SaveableStateProvider(step.toString()) {
                when (step) {
                    null -> if (intro) {
                        OnboardingView(onPair = { go(listOf(PairingStep.Scan)) })
                    } else {
                        WelcomeView(onScan = { go(listOf(PairingStep.Scan)) }, onEnter = { go(listOf(PairingStep.Enter)) })
                    }
                    PairingStep.Scan -> ScanView(onClose = { go(emptyList()) }, onEnter = { go(listOf(PairingStep.Enter)) }, onCode = ::open)
                    PairingStep.Enter -> EnterCodeView(knownHost.orEmpty(), onBack = { go(emptyList()) }, onPaste = ::open, onNext = { flow = flow.confirm(it) })
                    is PairingStep.Confirm -> ConfirmView(step.link, flow.phase, onBack = { go(emptyList()) }, onPair = { pair(step.link) })
                }
            }
        }
    }
}

/** Where the flow is, kept through a rotation; an attempt under way is not. */
private val FlowSaver = listSaver<PairingFlow, String>(
    save = { flow ->
        flow.path.map { step ->
            when (step) {
                PairingStep.Scan -> "scan"
                PairingStep.Enter -> "enter"
                is PairingStep.Confirm -> "confirm\n${step.link.host}\n${step.link.code}\n${step.link.name}"
            }
        }
    },
    restore = { saved ->
        PairingFlow(
            saved.map { text ->
                val parts = text.split("\n")
                when (parts[0]) {
                    "scan" -> PairingStep.Scan
                    "enter" -> PairingStep.Enter
                    else -> PairingStep.Confirm(PairingLink(parts[1], parts[2], parts[3]))
                }
            },
        )
    },
)
