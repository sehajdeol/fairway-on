package ca.fairway

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.content.Intent
import android.location.Location
import android.net.Uri
import android.provider.Settings
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.graphics.Color.TRANSPARENT
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.layout.*
import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.google.android.gms.location.*
import kotlinx.coroutines.launch

val CLUBS = listOf("Driver", "Wood", "Hybrid", "Iron", "Wedge", "Putter")
val PERMS = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
val THEMES = listOf("Light", "Dark", "Neon")

/** Neon is the high-contrast theme: hot pink, teal and purple on near-black, for bright sun. */
fun colorsFor(theme: String) = when (theme) {
    "Dark" -> darkColorScheme(primary = Color(0xFF8FD19E), onPrimary = Color(0xFF00210B),
        background = Color(0xFF121212), surface = Color(0xFF121212), onSurface = Color(0xFFECECEC),
        onBackground = Color(0xFFECECEC))
    "Neon" -> darkColorScheme(
        primary = Color(0xFFFF2E97), onPrimary = Color.Black,                 // hot pink
        secondary = Color(0xFF00F0E0), onSecondary = Color.Black,             // teal
        secondaryContainer = Color(0xFF00F0E0), onSecondaryContainer = Color.Black,
        tertiary = Color(0xFFC04BFF), onTertiary = Color.Black,               // purple
        background = Color(0xFF0A0612), surface = Color(0xFF0A0612),
        onBackground = Color.White, onSurface = Color.White, onSurfaceVariant = Color(0xFF00F0E0),
        surfaceVariant = Color(0xFF2A1440), outline = Color(0xFFC04BFF), outlineVariant = Color(0xFFC04BFF))
    else -> lightColorScheme(primary = Color(0xFF1F4D2E),
        background = Color.White, surface = Color.White, onSurface = Color(0xFF202124))
}

@Composable fun ThemePicker(m: GolfModel) = Row(verticalAlignment = Alignment.CenterVertically) {
    Text("Theme  ")
    THEMES.forEach { FilterChip(m.theme == it, { m.useTheme(it) }, { Text(it) }, Modifier.padding(end = 8.dp)) }
}

class GolfModel(app: Application) : AndroidViewModel(app) {
    val dao = Db.get(app).dao()
    private val prefs = app.getSharedPreferences("app", 0)
    var round by mutableStateOf<Round?>(null)
        private set
    var hole by mutableIntStateOf(prefs.getInt("hole", 1))
        private set
    var fix by mutableStateOf<Location?>(null)
    var saver by mutableStateOf(prefs.getBoolean("saver", false))
        private set
    var camera by mutableStateOf(prefs.getBoolean("camera", true))
        private set
    var theme by mutableStateOf(prefs.getString("theme", null)?.takeIf { it in THEMES } ?: "Light")
        private set
    var club by mutableStateOf("Driver")
    var swings by mutableStateOf(false)
    var camAt by mutableStateOf<Location?>(null)
    var locating by mutableStateOf(false)
    private var starting = false
    // Reopen the active round if Android closed the app in your pocket.
    init { val id = prefs.getLong("round", 0); if (id > 0) io { round = findRound(id) } }
    fun io(block: suspend GolfDao.() -> Unit) { viewModelScope.launch { dao.block() } }
    fun open(r: Round, at: Int = 1) { goTo(at); round = r; prefs.edit().putLong("round", r.id).apply() }
    fun goTo(n: Int) { hole = n; prefs.edit().putInt("hole", n).apply() }
    fun leave() { round = null; prefs.edit().remove("round").apply() }
    fun useSaver(on: Boolean) { saver = on; fix = null; prefs.edit().putBoolean("saver", on).apply() }
    fun enableCamera(on: Boolean) { camera = on; prefs.edit().putBoolean("camera", on).apply() }
    fun useTheme(t: String) { theme = t; prefs.edit().putString("theme", t).apply() }
    fun create(name: String, n: Int) = io {
        val id = add(Course(name = name.trim(), holes = n))
        add((1..n).map { Hole(id, it) })
    }
    fun start(c: Course, tee: String) {
        if (starting) return
        starting = true
        io { val r = Round(courseId = c.id, tee = tee); open(r.copy(id = add(r))); starting = false }
    }
}

fun yards(from: Location?, lat: Double?, lon: Double?): String {
    if (from == null || lat == null || lon == null) return "–"
    val out = FloatArray(1)
    Location.distanceBetween(from.latitude, from.longitude, lat, lon, out)
    return Math.round(out[0] * 1.09361f).toString()
}
/** A fix is usable if it is under 15 s old and accurate to within 20 m. */
fun Location?.good() = this != null && accuracy <= 20f &&
    SystemClock.elapsedRealtimeNanos() - elapsedRealtimeNanos < 15_000_000_000L

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val m: GolfModel = viewModel()
            // Status bar and navigation bar icons follow the theme: dark icons on Light, light icons otherwise.
            LaunchedEffect(m.theme) {
                val bars = if (m.theme == "Light") SystemBarStyle.light(TRANSPARENT, TRANSPARENT)
                    else SystemBarStyle.dark(TRANSPARENT)
                enableEdgeToEdge(bars, bars)
            }
            MaterialTheme(colorScheme = colorsFor(m.theme)) {
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.safeDrawingPadding().padding(16.dp)) {
                        val r = m.round
                        val at = m.camAt
                        if (m.swings) Page { SwingCoach { m.swings = false } }
                        else if (r == null) Page { Home(m) }
                        else if (at != null) Page { CameraScreen(m.club, "_r${r.id}_h${m.hole}", {
                            m.io { add(Shot(roundId = r.id, hole = m.hole, lat = at.latitude, lon = at.longitude, club = m.club)) }
                            m.camAt = null
                        }, { m.camAt = null }) }
                        else key(r.id) { Play(m, r) }
                    }
                }
            }
        }
    }
}

@Composable fun Page(content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
    verticalArrangement = Arrangement.spacedBy(10.dp), content = content)

@Composable fun Big(text: String, enabled: Boolean = true, onClick: () -> Unit) =
    Button(onClick, Modifier.fillMaxWidth().height(60.dp), enabled = enabled) { Text(text, fontSize = 20.sp) }

@Composable fun Home(m: GolfModel) {
    val courses by remember { m.dao.courses() }.collectAsState(emptyList())
    val rounds by remember { m.dao.rounds() }.collectAsState(emptyList())
    var name by remember { mutableStateOf("") }
    var tee by remember { mutableStateOf("White") }
    Text("Fairway ON", fontSize = 34.sp)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Tees  ")
        listOf("Blue", "White", "Red").forEach { FilterChip(tee == it, { tee = it }, { Text(it) }, Modifier.padding(end = 8.dp)) } }
    courses.forEach { c -> Big("Play ${c.name}") { m.start(c, tee) } }
    if (m.camera) Big("Swing Coach") { m.swings = true }
    OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("New course name") })
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(9, 18).forEach { n ->
            OutlinedButton({ m.create(name, n); name = "" }, enabled = name.isNotBlank()) { Text("Add $n holes") } }
    }
    if (rounds.isNotEmpty()) Text("Past rounds", fontSize = 22.sp)
    rounds.forEach { r ->
        val c = courses.find { it.id == r.courseId }?.name ?: ""
        TextButton({ m.open(r) }) { Text("$c · ${java.text.DateFormat.getDateInstance().format(r.started)} · ${r.tee}") }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Switch(m.camera, { m.enableCamera(it) }); Text("  Camera features") }
    ThemePicker(m)
}

@Composable fun Stepper(label: String, value: Int, min: Int, max: Int, onChange: (Int) -> Unit) =
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("$label: $value", Modifier.weight(1f), fontSize = 22.sp)
        OutlinedButton({ onChange(value - 1) }, Modifier.size(72.dp, 52.dp), enabled = value > min) { Text("−", fontSize = 24.sp) }
        Spacer(Modifier.width(12.dp))
        OutlinedButton({ onChange(value + 1) }, Modifier.size(72.dp, 52.dp), enabled = value < max) { Text("+", fontSize = 24.sp) }
    }

@SuppressLint("MissingPermission")
@Composable fun Play(m: GolfModel, r: Round) {
    val ctx = LocalContext.current
    val gps = remember { LocationServices.getFusedLocationProviderClient(ctx) }
    val holes by remember { m.dao.holes(r.courseId) }.collectAsState(emptyList())
    val scores by remember { m.dao.scores(r.id) }.collectAsState(emptyList())
    val shots by remember { m.dao.shots(r.id) }.collectAsState(emptyList())
    fun allowed() = ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == 0
    var granted by remember { mutableStateOf(allowed()) }
    var mapping by remember { mutableStateOf(false) }
    var denied by remember { mutableStateOf(false) }
    val askPerms = rememberLauncherForActivityResult(RequestMultiplePermissions()) { granted = allowed(); denied = !granted }
    // After a refusal (or if only Approximate was allowed) Android may stop showing the prompt,
    // so from then on the button opens the app's settings page instead.
    fun askLocation() {
        if (denied) ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)))
        else askPerms.launch(PERMS)
    }
    val export = rememberLauncherForActivityResult(CreateDocument("text/csv")) { uri ->
        if (uri != null) ctx.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { w ->
            w.write("type,hole,par,strokes,putts,penalties,fairway,gir,club,lat,lon,time\n")
            scores.forEach { s ->
                val par = holes.find { it.number == s.hole }?.par ?: 4
                w.write("score,${s.hole},$par,${s.strokes},${s.putts},${s.penalties},${s.fairway},${s.strokes - s.putts <= par - 2},,,,\n") }
            shots.forEach { w.write("shot,${it.hole},,,,,,,${it.club},${it.lat},${it.lon},${it.time}\n") }
        }
    }
    LaunchedEffect(Unit) { if (!granted) askPerms.launch(PERMS) }
    // GPS runs only while this screen is visible.
    LifecycleResumeEffect(granted, m.saver) {
        granted = allowed()
        val cb = object : LocationCallback() {
            override fun onLocationResult(res: LocationResult) { m.fix = res.lastLocation }
        }
        if (granted && !m.saver) gps.requestLocationUpdates(
            LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 4000).build(), cb, Looper.getMainLooper())
        onPauseOrDispose { gps.removeLocationUpdates(cb) }
    }
    BackHandler { m.leave() }
    val h = holes.find { it.number == m.hole } ?: return
    val score = scores.find { it.hole == m.hole }
    val s = score ?: Score(r.id, m.hole, h.par)
    val here = shots.filter { it.hole == m.hole }
    val fix = m.fix
    fun toast(t: String) = Toast.makeText(ctx, t, Toast.LENGTH_SHORT).show()
    // Uses the current fix if fresh, otherwise gets a new one (needed in Battery Saver).
    fun withFix(use: (Location) -> Unit) {
        val f = m.fix
        if (!granted) askLocation()
        else if (f != null && f.good()) use(f)
        else if (!m.locating) {
            m.locating = true
            gps.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null).addOnCompleteListener { t ->
                m.locating = false
                val l = if (t.isSuccessful) t.result else null
                m.fix = l
                if (l != null && l.good()) use(l) else toast("GPS too weak, try again")
            }
        }
    }
    fun put(n: Score) { m.io { save(n.copy(putts = n.putts.coerceAtMost(n.strokes - 1),
        penalties = n.penalties.coerceAtMost(n.strokes - 1))) } }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(key(m.hole) { rememberScrollState() }),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Hole ${h.number} · Par ${h.par}", fontSize = 26.sp)
            Text(yards(fix, h.cLat, h.cLon), Modifier.align(Alignment.CenterHorizontally), fontSize = 88.sp)
            Text(if (h.cLat == null) "Green not mapped yet (see Map this green)"
                else "Front ${yards(fix, h.fLat, h.fLon)}   Back ${yards(fix, h.bLat, h.bLon)} (yd)", fontSize = 22.sp)
            if (!granted) {
                if (denied) Text("Fairway ON needs Precise location. In settings, tap Permissions > Location, " +
                    "choose \"Allow only while using the app\" and turn on \"Use precise location\".")
                Big(if (denied) "Open settings" else "Allow precise location") { askLocation() }
            }
            else Text(if (fix == null) "No GPS fix yet" else "GPS ±${fix.accuracy.toInt()} m" + if (fix.good()) "" else " (weak or old)")
            if (m.saver) OutlinedButton({ m.fix = null; withFix { } }) { Text("Update distance") }
            here.lastOrNull()?.let { Text("${yards(fix, it.lat, it.lon)} yd from last ${it.club}", fontSize = 20.sp) }
            Stepper(if (score == null) "Score (unsaved)" else "Score", s.strokes, 1, 20) { put(s.copy(strokes = it)) }
            if (score == null) OutlinedButton({ put(s) }) { Text("Save ${h.par} as score") }
            Stepper("Putts", s.putts.coerceAtMost(s.strokes - 1), 0, s.strokes - 1) { put(s.copy(putts = it)) }
            Stepper("Penalties", s.penalties, 0, s.strokes - 1) { put(s.copy(penalties = it)) }
            if (h.par > 3) FilterChip(s.fairway, { put(s.copy(fairway = !s.fairway)) }, { Text("Fairway hit") })
            val par = scores.sumOf { sc -> holes.find { it.number == sc.hole }?.par ?: 4 }
            val gir = scores.count { sc -> sc.strokes - sc.putts <= (holes.find { it.number == sc.hole }?.par ?: 4) - 2 }
            Text("Round: ${scores.sumOf { it.strokes }} (${"%+d".format(scores.sumOf { it.strokes } - par)}) · ${scores.size} holes · " +
                "${scores.sumOf { it.putts }} putts · $gir GIR · ${scores.sumOf { it.penalties }} penalties", fontSize = 18.sp)
            HorizontalDivider()
            TextButton({ mapping = !mapping }) { Text("Map this green") }
            if (mapping) {
                Row(verticalAlignment = Alignment.CenterVertically) { Text("Par  ")
                    (3..5).forEach { p -> FilterChip(h.par == p, { m.io { setPar(h.courseId, h.number, p) } }, { Text("$p") }) } }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("Front", "Center", "Back").forEach { spot ->
                        OutlinedButton({ withFix { f -> m.io { when (spot) {
                            "Front" -> setFront(h.courseId, h.number, f.latitude, f.longitude)
                            "Center" -> setCenter(h.courseId, h.number, f.latitude, f.longitude)
                            else -> setBack(h.courseId, h.number, f.latitude, f.longitude) } }
                            toast("$spot saved") } }) { Text(spot) }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(m.saver, { m.useSaver(it) }); Text("  Battery Saver") }
            ThemePicker(m)
            Row {
                TextButton({ export.launch("round-${r.id}.csv") }) { Text("Export CSV") }
                TextButton({ m.leave() }) { Text("Home") }
            }
        }
        // Thumb zone: the controls used on every shot and hole stay fixed here.
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            CLUBS.forEach { FilterChip(m.club == it, { m.club = it }, { Text(it) }, Modifier.padding(end = 8.dp)) } }
        Big(if (m.locating) "Getting GPS…" else "Record shot (${here.size})", enabled = !m.locating) {
            val club = m.club
            withFix { f -> m.io { add(Shot(roundId = r.id, hole = h.number, lat = f.latitude, lon = f.longitude, club = club)) } }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            OutlinedButton({ m.goTo(m.hole - 1) }, enabled = m.hole > 1) { Text("‹ Prev") }
            TextButton({ here.lastOrNull()?.let { m.io { delete(it) } } }, enabled = here.isNotEmpty()) { Text("Undo") }
            if (m.camera) TextButton({ withFix { m.camAt = it } }) { Text("Film") }
            OutlinedButton({ m.goTo(m.hole + 1) }, enabled = m.hole < holes.size) { Text("Next ›") }
        }
    }
}
