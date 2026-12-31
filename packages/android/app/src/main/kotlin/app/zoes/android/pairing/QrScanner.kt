package app.zoes.android.pairing

import android.os.Handler
import android.os.Looper
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.zoes.client.readQr
import java.util.concurrent.Executors
import kotlinx.coroutines.awaitCancellation

/** The back camera's picture, and every QR code it reads, on the main thread. */
@Composable
fun QrScanner(onCode: (String) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val report by rememberUpdatedState(onCode)
    // A TextureView, so the picture takes the corners and the alpha it is given.
    val view = remember { PreviewView(context).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
    LaunchedEffect(owner) {
        val cameras = ProcessCameraProvider.awaitInstance(context)
        val preview = Preview.Builder().build().apply { surfaceProvider = view.surfaceProvider }
        val size = ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)
        val frames = ImageAnalysis.Builder().setResolutionSelector(ResolutionSelector.Builder().setResolutionStrategy(size).build()).build()
        val worker = Executors.newSingleThreadExecutor()
        val main = Handler(Looper.getMainLooper())
        frames.setAnalyzer(worker) { frame -> frame.use { read(it)?.let { text -> main.post { report(text) } } } }
        try {
            cameras.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, frames)
            awaitCancellation()
        } catch (_: IllegalArgumentException) {
            // No back camera: the viewfinder stays empty, and "Enter code instead" is below it.
        } finally {
            cameras.unbind(preview, frames)
            worker.shutdown()
        }
    }
    AndroidView({ view }, modifier)
}

private fun read(frame: ImageProxy): String? {
    val luminance = frame.planes[0]
    val bytes = ByteArray(luminance.buffer.remaining()).also { luminance.buffer.get(it) }
    return readQr(bytes, luminance.rowStride, frame.width, frame.height)
}
