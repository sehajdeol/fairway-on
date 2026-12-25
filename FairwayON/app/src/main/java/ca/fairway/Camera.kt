package ca.fairway

import android.Manifest
import android.content.Context
import android.util.Range
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.*
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun swingDir(c: Context) = File(c.noBackupFilesDir, "swings").apply { mkdirs() }

fun videoCapture(fps60: Boolean): VideoCapture<Recorder> =
    VideoCapture.Builder(Recorder.Builder().setQualitySelector(QualitySelector.from(
        Quality.FHD, FallbackStrategy.lowerQualityOrHigherThan(Quality.FHD))).build())
        .apply { if (fps60) setTargetFrameRate(Range(60, 60)) }.build()

@Composable fun Player(file: File, speed: Float, modifier: Modifier) = key(file, speed) {
    AndroidView({ VideoView(it).apply {
        setVideoPath(file.path)
        setOnPreparedListener { p -> p.isLooping = true; p.playbackParams = p.playbackParams.setSpeed(speed) }
    } }, modifier)
}

/** The camera is bound only while this screen is shown. tag links a video to a round shot. */
@Composable fun CameraScreen(club: String, tag: String, onSaved: () -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var granted by remember { mutableStateOf(ctx.checkSelfPermission(Manifest.permission.CAMERA) == 0) }
    var denied by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(RequestPermission()) { granted = it; denied = !it }
    var angle by remember { mutableStateOf("FaceOn") }
    var clip by remember { mutableStateOf<File?>(null) }
    var wait by remember { mutableIntStateOf(0) }
    var recording by remember { mutableStateOf<Recording?>(null) }
    // Asks for 60 fps for smoother slow motion; replaced by a normal-speed capture if the camera refuses it.
    var video by remember { mutableStateOf(videoCapture(fps60 = true)) }
    LifecycleResumeEffect(Unit) {
        if (!granted && ctx.checkSelfPermission(Manifest.permission.CAMERA) == 0) granted = true
        onPauseOrDispose { }
    }
    val root = LocalView.current
    val active = wait > 0 || recording != null
    DisposableEffect(active) { root.keepScreenOn = active; onDispose { root.keepScreenOn = false } }
    LaunchedEffect(Unit) { if (!granted) ask.launch(Manifest.permission.CAMERA) }
    BackHandler { onClose() }

    fun record() {
        val tmp = File(ctx.cacheDir, "swing.mp4")
        val out = FileOutputOptions.Builder(tmp).setDurationLimitMillis(10_000).build()
        recording = video.output.prepareRecording(ctx, out).start(ctx.mainExecutor) { e ->
            if (e is VideoRecordEvent.Finalize) {
                recording = null
                if (e.error == VideoRecordEvent.Finalize.ERROR_NONE ||
                    e.error == VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED) clip = tmp
            }
        }
    }
    LaunchedEffect(wait) { if (wait > 0) { delay(1000); if (wait == 1) record(); wait-- } }

    val done = clip
    if (done != null) {
        Player(done, 0.25f, Modifier.fillMaxWidth().height(420.dp))
        Big("Save") {
            val now = Date()
            val day = SimpleDateFormat("yyyyMMdd", Locale.US).format(now)
            val time = SimpleDateFormat("HHmmss", Locale.US).format(now)
            if (done.renameTo(File(swingDir(ctx), "${day}_${club}_${angle}_$time$tag.mp4"))) { clip = null; onSaved() }
        }
        OutlinedButton({ done.delete(); clip = null }) { Text("Discard") }
    } else if (granted) {
        Row { listOf("FaceOn", "DownLine").forEach {
            Chip(angle == it, { angle = it }, { Text(it) }, Modifier.padding(end = 8.dp)) } }
        Text(if (angle == "FaceOn") "Phone faces your chest, about hand height. Keep whole body and club in frame."
            else "Phone behind you, on the line through your hands, pointing at the target.")
        Box(Modifier.fillMaxWidth().height(420.dp).clip(RoundedCornerShape(24.dp)), contentAlignment = Alignment.Center) {
            AndroidView({ c ->
                val view = PreviewView(c).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE }
                val future = ProcessCameraProvider.getInstance(c)
                future.addListener({
                    if (view.isAttachedToWindow) {
                        val preview = Preview.Builder().build().also { it.setSurfaceProvider(view.surfaceProvider) }
                        fun bind(v: VideoCapture<Recorder>) = runCatching {
                            future.get().unbindAll()
                            future.get().bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, v)
                        }.isSuccess
                        fun toast(t: String) = android.widget.Toast.makeText(c, t, android.widget.Toast.LENGTH_LONG).show()
                        if (!bind(video)) {
                            val normal = videoCapture(fps60 = false)
                            if (bind(normal)) { video = normal; toast("60 fps not available, recording at normal frame rate") }
                            else toast("Camera unavailable")
                        }
                    }
                }, c.mainExecutor)
                view
            }, Modifier.fillMaxSize(), onRelease = {
                recording?.stop()
                ProcessCameraProvider.getInstance(ctx).let { if (it.isDone) it.get().unbindAll() }
            })
            Box(Modifier.width(2.dp).fillMaxHeight().background(Color.White))
            if (wait > 0) Text("$wait", fontSize = 96.sp, color = Color.White)
        }
        Big(if (recording != null) "Stop" else if (wait > 0) "Cancel" else "Record (10 s delay)") {
            if (recording != null) recording?.stop() else wait = if (wait > 0) 0 else 10
        }
    } else {
        if (denied) Text("Camera access is off. In settings, tap Permissions > Camera and allow it while using the app.")
        Big(if (denied) "Open settings" else "Allow camera") {
            if (denied) ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.fromParts("package", ctx.packageName, null)))
            else ask.launch(Manifest.permission.CAMERA)
        }
    }
    TextButton(onClose) { Text("Close camera") }
}

@Composable fun SwingCoach(onClose: () -> Unit) {
    val ctx = LocalContext.current
    var club by remember { mutableStateOf("Iron") }
    var recording by remember { mutableStateOf(false) }
    var version by remember { mutableIntStateOf(0) }
    var picked by remember { mutableStateOf(listOf<File>()) }
    var speed by remember { mutableFloatStateOf(0.25f) }
    var confirm by remember { mutableStateOf<File?>(null) }
    if (recording) { CameraScreen(club, "", { version++ }, { recording = false }); return }
    BackHandler { onClose() }
    Text("Swing Coach", Modifier.padding(start = 4.dp, top = 12.dp), style = MaterialTheme.typography.headlineLarge)
    Row(Modifier.horizontalScroll(rememberScrollState())) { CLUBS.forEach {
        Chip(club == it, { club = it }, { Text(it) }, Modifier.padding(end = 8.dp)) } }
    Big("Record $club swings") { recording = true }
    if (picked.isNotEmpty()) {
        Row { picked.forEach { Player(it, speed, Modifier.weight(1f).height(300.dp)) } }
        Row { listOf(0.125f, 0.25f, 1f).forEach {
            Chip(speed == it, { speed = it }, { Text("${it}×") }, Modifier.padding(end = 8.dp)) } }
    }
    Text("Tap up to two swings to compare.")
    val files = remember(version) { swingDir(ctx).listFiles().orEmpty().filter { it.isFile }.sortedByDescending { it.name } }
    val storageBytes = remember(version) { files.sumOf { it.length() } }
    val storageLabel = when {
        storageBytes >= 1_000_000_000L -> "%.2f GB".format(Locale.US, storageBytes / 1_000_000_000.0)
        storageBytes >= 1_000_000L -> "%.0f MB".format(Locale.US, storageBytes / 1_000_000.0)
        else -> "%.0f KB".format(Locale.US, storageBytes / 1_000.0)
    }
    Caption("${files.size} saved clips · ${storageLabel} used. Manage clips below; no automatic deletion.")
    files.groupBy { it.name.split("_").take(3).joinToString("_") }.forEach { (session, clips) ->
        val (d, c, a) = session.split("_")
        Text("${d.take(4)}-${d.substring(4, 6)}-${d.drop(6)} · $c · ${if (a == "FaceOn") "Face-on" else "Down the line"}", style = MaterialTheme.typography.titleMedium)
        clips.forEach { f ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Chip(f in picked, { picked = if (f in picked) picked - f else (picked + f).takeLast(2) },
                    {
                    val p = f.nameWithoutExtension.split("_")
                    Text(p[3].chunked(2).joinToString(":") + (p.getOrNull(5)?.let { " · hole " + it.drop(1) } ?: ""))
                }, Modifier.weight(1f))
                TextButton({ if (confirm == f) { picked = picked - f; f.delete(); version++ } else confirm = f }) {
                    Text(if (confirm == f) "Confirm" else "Delete") }
            }
        }
    }
    TextButton(onClose) { Text("Home") }
}
