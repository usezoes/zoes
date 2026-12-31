package app.zoes.android.pairing

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.zoes.android.R
import app.zoes.android.design.DitherBackground
import app.zoes.android.design.Motion
import app.zoes.android.design.Radius
import app.zoes.android.design.StatusMark
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.ZoesTheme
import app.zoes.android.design.fades
import app.zoes.android.design.rememberHaptics
import app.zoes.domain.Dither
import app.zoes.domain.Status

/** Fixed: a viewfinder looks the same in both appearances. */
private val Ground = Color(0xFF0C0C0B)
private val Hint = Color(0xFFC9C9C4)
private val ErrorText = Color(0xFFFFB4B0)
private val ErrorFill = Color(0x29E5484D)

/** `onCode` takes each code once and says whether it was a pairing code. */
@Composable
fun ScanView(onClose: () -> Unit, onEnter: () -> Unit, onCode: (String) -> Boolean) {
    val context = LocalContext.current
    val haptics = rememberHaptics()
    fun granted() = context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    // Null until the camera permission is known.
    var allowed by remember { mutableStateOf(if (granted()) true else null) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
    LaunchedEffect(Unit) { if (allowed == null) ask.launch(Manifest.permission.CAMERA) }
    LifecycleResumeEffect(Unit) {
        if (granted()) allowed = true
        onPauseOrDispose {}
    }
    var notOurs by rememberSaveable { mutableStateOf(false) }
    var seen by rememberSaveable { mutableStateOf<String?>(null) }
    val denied = allowed == false
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    DarkSystemBars()
    ZoesTheme(dark = true) {
        Box(Modifier.fillMaxSize().background(Ground)) {
            if (!denied) DitherBackground(Dither.scanner, Modifier.fillMaxSize())
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                PairingBar(R.drawable.ic_x, "Close", onClose, Modifier.padding(top = max(top, 54.dp)), "Scan pairing code", Color.White)
                Spacer(Modifier.weight(1f))
                Box(Modifier.padding(bottom = 60.dp)) {
                    if (denied) NoCamera() else {
                        Viewfinder(allowed == true, notOurs) { text ->
                            if (text != seen) {
                                seen = text
                                if (onCode(text)) {
                                    haptics.success()
                                } else if (!notOurs) {
                                    notOurs = true
                                    haptics.warning()
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                EnterInstead(onEnter, Modifier.padding(start = 16.dp, end = 16.dp, bottom = max(bottom, 44.dp)))
            }
        }
    }
}

@Composable
private fun Viewfinder(on: Boolean, notOurs: Boolean, onCode: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(250.dp)) {
            if (on) QrScanner(onCode, Modifier.fillMaxSize().padding(38.dp).alpha(0.92f).clip(RoundedCornerShape(12.dp)))
            ScanBrackets()
            ScanLine()
        }
        Crossfade(notOurs, animationSpec = Motion.snappy(), label = "hint") { wrong ->
            if (wrong) {
                Row(
                    Modifier.background(ErrorFill, CircleShape).padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatusMark(Status.FAILED, 11.dp)
                    Text("That isn’t a Zoes pairing code.", fontSize = 17.sp, fontWeight = FontWeight.Medium, color = ErrorText)
                }
            } else {
                Text("Point at the QR code on your machine.", style = Zoes.body, color = Hint)
            }
        }
    }
}

@Composable
private fun NoCamera() {
    val context = LocalContext.current
    val tile = RoundedCornerShape(18.dp)
    Column(verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(64.dp).background(Color.White.copy(alpha = 0.08f), tile).border(1.dp, Color.White.copy(alpha = 0.1f), tile),
            contentAlignment = Alignment.Center,
        ) { ZIcon(R.drawable.ic_camera, tint = Hint, size = 28.dp) }
        Text("Zoes can’t use the camera.", style = Zoes.headline, color = Color.White)
        Box(
            Modifier.fades {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
            }.height(40.dp).background(Color(0xFFF3F3F0), CircleShape).padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) { Text("Allow in Settings", style = Zoes.headline, color = Color(0xFF111111)) }
    }
}

@Composable
private fun EnterInstead(onClick: () -> Unit, modifier: Modifier) {
    val shape = RoundedCornerShape(Radius.card)
    Row(
        modifier.fillMaxWidth().fades(onClick = onClick).height(44.dp).background(Color.White.copy(alpha = 0.1f), shape)
            .border(1.dp, Color.White.copy(alpha = 0.12f), shape),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ZIcon(R.drawable.ic_keyboard, tint = Color.White, size = 18.dp)
        Text("Enter code instead", style = Zoes.headline, color = Color.White)
    }
}
