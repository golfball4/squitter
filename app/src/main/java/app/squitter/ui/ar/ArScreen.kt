package app.squitter.ui.ar

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.squitter.AppContainer
import app.squitter.domain.Aircraft
import app.squitter.domain.AltitudeColors
import app.squitter.ui.Format
import app.squitter.ui.LocalFormat
import kotlin.math.atan
import kotlin.math.tan

/** Camera view with labels over the aircraft in the sky. */
@Composable
fun ArScreen(container: AppContainer, onBack: () -> Unit, onChoose: (Aircraft) -> Unit) {
    val context = LocalContext.current
    var cameraGranted by remember { mutableStateOf(granted(context, Manifest.permission.CAMERA)) }
    var locationGranted by remember { mutableStateOf(container.location.hasPermission()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        cameraGranted = result[Manifest.permission.CAMERA] == true || granted(context, Manifest.permission.CAMERA)
        locationGranted = container.location.hasPermission()
    }
    LaunchedEffect(Unit) {
        if (!cameraGranted || !locationGranted) {
            launcher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
    }
    // The projection maths assume portrait.
    DisposableEffect(Unit) {
        val activity = context as? Activity
        val previous = activity?.requestedOrientation
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        onDispose { if (previous != null) activity.requestedOrientation = previous }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (cameraGranted) CameraPreview(Modifier.fillMaxSize())
        val settings by container.settings.settings.collectAsState()
        if (locationGranted || settings.homeLocation != null) {
            ArOverlay(container, onChoose)
        } else {
            Text("Allow location so Squitter knows where you're standing.", color = Color.White, modifier = Modifier.align(Alignment.Center).padding(24.dp))
        }
        IconButton(onClick = onBack, modifier = Modifier.statusBarsPadding().padding(8.dp)) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
        }
        if (!cameraGranted) {
            TextButton(onClick = { launcher.launch(arrayOf(Manifest.permission.CAMERA)) }, modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding()) {
                Text("Allow camera")
            }
        }
    }
}

@Composable
private fun CameraPreview(modifier: Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
    DisposableEffect(lifecycleOwner) {
        val future = ProcessCameraProvider.getInstance(context)
        var provider: ProcessCameraProvider? = null
        future.addListener({
            provider = future.get()
            val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
            runCatching {
                provider?.unbindAll()
                provider?.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview)
            }
        }, ContextCompat.getMainExecutor(context))
        onDispose { provider?.unbindAll() }
    }
    AndroidView(factory = { previewView }, modifier = modifier)
}

@Composable
private fun ArOverlay(container: AppContainer, onChoose: (Aircraft) -> Unit) {
    val fmt = LocalFormat.current
    val context = LocalContext.current
    val (me, aircraft) = rememberAroundMe(container)
    val orientation by rememberOrientation()
    val fov = remember { backCameraFov(context) }
    val declination = remember(me) { declinationAt(me) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) withFrameMillis { now = System.currentTimeMillis() } }
    // Last drawn label positions for tap handling.
    val hitBoxes = remember { mutableListOf<Pair<Offset, Aircraft>>() }

    Box(Modifier.fillMaxSize()) {
        Canvas(
            Modifier.fillMaxSize().pointerInput(Unit) {
                detectTapGestures { tap ->
                    hitBoxes.minByOrNull { (p, _) -> (p - tap).getDistance() }
                        ?.takeIf { (p, _) -> (p - tap).getDistance() < 120f }
                        ?.let { onChoose(it.second) }
                }
            },
        ) {
            hitBoxes.clear()
            val o = orientation ?: return@Canvas
            val loc = me ?: return@Canvas
            // Fit the camera's field of view to the screen the way FILL_CENTER crops it.
            val aspect = size.width / size.height
            var tanH = tan(Math.toRadians(fov.first / 2)).toFloat()
            var tanV = tan(Math.toRadians(fov.second / 2)).toFloat()
            if (aspect < tanH / tanV) tanH = tanV * aspect else tanV = tanH / aspect
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                textSize = 14.dp.toPx(); color = android.graphics.Color.WHITE
                setShadowLayer(6f, 0f, 0f, android.graphics.Color.BLACK)
                typeface = android.graphics.Typeface.DEFAULT_BOLD
            }
            val small = android.graphics.Paint(paint).apply { textSize = 11.dp.toPx(); typeface = android.graphics.Typeface.DEFAULT }
            sightings(aircraft, loc, now).sortedByDescending { it.distanceNm }.forEach { s ->
                val d = o.toDevice(s.bearingDeg, s.elevationDeg, declination)
                if (d[2] >= -0.05f) return@forEach // behind the camera
                val x = (d[0] / -d[2]) / tanH
                val y = (d[1] / -d[2]) / tanV
                if (x < -1.2f || x > 1.2f || y < -1.2f || y > 1.2f) return@forEach
                val px = (x + 1) / 2 * size.width
                val py = (1 - y) / 2 * size.height
                val color = Color(AltitudeColors.colorFor(s.aircraft.altitudeFt, false))
                val r = (18 - s.distanceNm / 4).toFloat().coerceIn(6f, 18f).dp.toPx()
                drawCircle(color, radius = r, center = Offset(px, py), style = Stroke(width = 2.5.dp.toPx()))
                drawContext.canvas.nativeCanvas.apply {
                    drawText(Format.title(s.aircraft), px + r + 6, py - 2, paint)
                    drawText(
                        listOfNotNull(s.aircraft.typeCode, fmt.altitude(s.aircraft), fmt.distance(s.distanceNm)).joinToString(" · "),
                        px + r + 6, py + 14.dp.toPx(), small,
                    )
                }
                hitBoxes += Offset(px, py) to s.aircraft
            }
        }
        Column(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp)
                .background(Color(0x99000000), MaterialTheme.shapes.medium).padding(horizontal = 14.dp, vertical = 8.dp),
        ) {
            Text(
                if (me == null) "Waiting for location…" else "${aircraft.size} aircraft within 40 nm · tap a label to open it",
                color = Color.White, style = MaterialTheme.typography.labelMedium,
            )
            Text("Positions are approximate; calibrate the compass if labels drift.", color = Color(0xFFB0B7C2), style = MaterialTheme.typography.labelSmall)
        }
    }
}

private fun granted(context: Context, permission: String) =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

/** (horizontal, vertical) field of view in degrees for the back camera held in portrait. */
private fun backCameraFov(context: Context): Pair<Double, Double> = runCatching {
    val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    val id = cm.cameraIdList.first { cm.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK }
    val chars = cm.getCameraCharacteristics(id)
    val focal = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)!!.first()
    val sensor = chars.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)!!
    // The sensor's long side runs along the phone's long side in portrait.
    val h = Math.toDegrees(2 * atan(sensor.height / (2.0 * focal)))
    val v = Math.toDegrees(2 * atan(sensor.width / (2.0 * focal)))
    h to v
}.getOrDefault(50.0 to 65.0)
