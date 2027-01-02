package io.github.lengsukq.opaldesk.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.plugins.CarCalibrationResult
import io.github.lengsukq.opaldesk.plugins.CarTouchFit
import io.github.lengsukq.opaldesk.plugins.CarTouchSession
import kotlinx.coroutines.delay

/** Render in the encoded desktop, outside the workspace/overscan transform. Never on display 0 or child VD. */
@Composable internal fun CarTouchTarget(displayId: Int) {
    val s by CarTouchSession.status.collectAsState()
    val remote by BridgeClient.remoteStatusFlow.collectAsState()
    val g = s.geometry ?: return
    val view = LocalView.current
    if (displayId <= 0 || displayId != view.display?.displayId ||
        !remote.hasActiveProjectionDesktop || remote.desktopDisplayId != displayId) return
    val owner = s.owner
    val densityDpi = LocalConfiguration.current.densityDpi
    var dimensions by remember(owner,displayId) { mutableStateOf(IntSize.Zero) }
    Box(Modifier.fillMaxSize().onSizeChanged { dimensions = it }) {
        val exact = dimensions.width == g.width && dimensions.height == g.height
        DisposableEffect(owner,displayId,exact,densityDpi) {
            CarTouchSession.rendered(owner,exact,densityDpi)
            onDispose { CarTouchSession.rendered(owner,false) }
        }
        val step = s.step
        if (!exact || (step < 0 && !s.awaitingResult)) return@Box
        val target = CarTouchFit.targets.getOrNull(step) ?: CarTouchFit.check
        val zh = LocalConfiguration.current.locales[0].language == "zh"
        // Consume locally generated input too, to prevent accidental activation under the target.
        Box(Modifier.fillMaxSize().background(Color(0xFF18202C)).pointerInput(owner) {
            awaitEachGesture {
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    event.changes.forEach { it.consume() }
                } while (event.changes.any { it.pressed })
            }
        }) {
            if (step >= 0) {
                Canvas(Modifier.fillMaxSize()) {
                    val p = Offset((size.width-1)*target.x.toFloat(),(size.height-1)*target.y.toFloat())
                    val radius = (size.minDimension*.028f).coerceIn(8f,48f)
                    drawCircle(Color.White,radius,p,style=Stroke((radius*.12f).coerceAtLeast(2f)))
                    drawCircle(Color(0xFF87EBD0),radius*.18f,p)
                }
                OpalText(text=if (zh) "点按车机上的靶心  ${step+1}/5" else "Tap the target on the car screen  ${step+1}/5",
                    modifier=Modifier.align(Alignment.BottomCenter).padding(bottom=12.dp),color=Color.White,fontSize=14.sp)
            } else {
                val saved = s.result == CarCalibrationResult.SAVED
                Column(Modifier.align(Alignment.Center).padding(20.dp),horizontalAlignment=Alignment.CenterHorizontally,
                    verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    OpalText(text=if (saved) { if (zh) "校准已验证并生效" else "Calibration verified and active" }
                        else carCalibrationFailure(s.reason,zh),color=if(saved) Color(0xFF87EBD0) else Color.White,fontSize=22.sp)
                    OpalText(text=if (zh) "请在手机车机输出与触控页面返回桌面或重试" else "Use Car display & touch on the phone to return or retry.",
                        color=Color.White,fontSize=14.sp)
                }
            }
        }
        if (step >= 0) LaunchedEffect(owner,step) {
            // Do not start sampling a target until its frame is submitted.
            withFrameNanos { }; CarTouchSession.presented(owner,step)
            delay(60_000); CarTouchSession.stop(owner)
        }
    }
}
