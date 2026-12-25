package ca.fairway

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.content.Intent
import android.graphics.Color.TRANSPARENT
import android.location.Location
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.animation.*
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
    "Dark" -> darkColorScheme(
        primary = Color(0xFF8FD8A0), onPrimary = Color(0xFF00210B),
        secondary = Color(0xFFA9CBB1), secondaryContainer = Color(0xFF26402D), onSecondaryContainer = Color(0xFFD2EED8),
        background = Color(0xFF0B120E), surface = Color(0xFF111A15), surfaceVariant = Color(0xFF1E2A22),
        onBackground = Color(0xFFECF1ED), onSurface = Color(0xFFECF1ED), onSurfaceVariant = Color(0xFFA3B2A8),
        outline = Color(0xFF4A5A4F), outlineVariant = Color(0xFF2C3A31))
    "Neon" -> darkColorScheme(
        primary = Color(0xFFFF2E97), onPrimary = Color.Black,                 // hot pink
        secondary = Color(0xFF00F0E0), onSecondary = Color.Black,             // teal
        secondaryContainer = Color(0xFF00F0E0), onSecondaryContainer = Color.Black,
        tertiary = Color(0xFFC04BFF), onTertiary = Color.Black,               // purple
        background = Color(0xFF07040D), surface = Color(0xFF0E0718),
        onBackground = Color.White, onSurface = Color.White, onSurfaceVariant = Color(0xFF7FF7EE),
        surfaceVariant = Color(0xFF2A1440), outline = Color(0xFFC04BFF), outlineVariant = Color(0xFF5B2A80))
    else -> lightColorScheme(
        primary = Color(0xFF1C6B3A), onPrimary = Color.White,
        secondary = Color(0xFF4A6B52), secondaryContainer = Color(0xFFD3EBD8), onSecondaryContainer = Color(0xFF0D2414),
        background = Color(0xFFF4F8F3), surface = Color(0xFFF8FBF7), surfaceVariant = Color(0xFFE2ECE1),
        onBackground = Color(0xFF17201A), onSurface = Color(0xFF17201A), onSurfaceVariant = Color(0xFF56635A),
        outline = Color(0xFFB4C2B7), outlineVariant = Color(0xFFD7E1D7))
}

@Composable fun ThemePicker(m: GolfModel) = Row(verticalAlignment = Alignment.CenterVertically) {
    Text("Theme", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
    THEMES.forEach { Chip(m.theme == it, { m.useTheme(it) }, { Text(it) }, Modifier.padding(start = 8.dp)) }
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
    var importing by mutableStateOf(prefs.getInt("courseData", 0) < COURSE_DATA_VERSION)
        private set
    private var starting = false
    init {
        // Reopen the active round if Android closed the app in your pocket.
        val id = prefs.getLong("round", 0); if (id > 0) io { round = findRound(id) }
        // Load the bundled courses on first launch (and when a newer course file ships).
        if (importing) viewModelScope.launch {
            runCatching { importCourses(app, Db.get(app)) }
                .onSuccess { prefs.edit().putInt("courseData", COURSE_DATA_VERSION).apply() }
                .onFailure { Toast.makeText(app, "Could not load course data", Toast.LENGTH_LONG).show() }
            importing = false
        }
    }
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

/** Pure distance helper, so its yardage conversion can be covered by JVM tests. */
fun distanceYards(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Int {
    val dLat = Math.toRadians(lat2 - lat1)
    val dLon = Math.toRadians(lon2 - lon1)
    val a = (Math.sin(dLat / 2) * Math.sin(dLat / 2) +
        Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) *
        Math.sin(dLon / 2) * Math.sin(dLon / 2)).coerceIn(0.0, 1.0)
    val metres = 2 * 6_371_000.0 * Math.atan2(Math.sqrt(a), Math.sqrt(1.0 - a))
    return Math.round(metres * 1.09361).toInt()
}

fun yards(from: Location?, lat: Double?, lon: Double?): String {
    // Never show a precise-looking yardage from a weak or stale fix.
    if (from == null || !from.good() || lat == null || lon == null) return "–"
    return distanceYards(from.latitude, from.longitude, lat, lon).toString()
}
/** A fix is usable if it is under 15 s old and accurate to within 20 m. */
fun Location?.good() = this != null && accuracy <= 20f &&
    SystemClock.elapsedRealtimeNanos() - elapsedRealtimeNanos < 15_000_000_000L

/** Which page is showing. Holding the round and position here lets the old page animate out intact. */
data class Screen(val key: String, val round: Round? = null, val at: Location? = null)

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
            MaterialTheme(colorScheme = colorsFor(m.theme), typography = FairwayType) {
                CompositionLocalProvider(LocalLook provides rememberLook(m.theme),
                    LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
                    Backdrop {
                        val r = m.round; val at = m.camAt
                        val screen = when {
                            m.swings -> Screen("swings")
                            r == null -> Screen("home")
                            at != null -> Screen("camera", r, at)
                            else -> Screen("play${r.id}", r)
                        }
                        // Pages rise gently into place and fade; the old page fades out quickly.
                        AnimatedContent(screen, Modifier.safeDrawingPadding(), contentKey = { it.key }, transitionSpec = {
                            (fadeIn(tween(380, delayMillis = 70)) +
                                slideInVertically(tween(420, easing = FastOutSlowInEasing)) { it / 18 } +
                                scaleIn(tween(420, easing = FastOutSlowInEasing), initialScale = 0.98f)) togetherWith
                                fadeOut(tween(160))
                        }, label = "page") { s ->
                            Box(Modifier.padding(horizontal = 16.dp).padding(top = 8.dp)) {
                                when {
                                    s.key == "swings" -> Page { SwingCoach { m.swings = false } }
                                    s.key == "home" -> Page { Home(m) }
                                    s.key == "camera" -> Page {
                                        val round = s.round!!; val spot = s.at!!
                                        CameraScreen(m.club, "_r${round.id}_h${m.hole}", {
                                            m.io { add(Shot(roundId = round.id, hole = m.hole, lat = spot.latitude, lon = spot.longitude, club = m.club)) }
                                            m.camAt = null
                                        }, { m.camAt = null })
                                    }
                                    else -> Play(m, s.round!!)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable fun Page(content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp), content = content)

@SuppressLint("MissingPermission")
@Composable fun Home(m: GolfModel) {
    val ctx = LocalContext.current
    val courses by remember { m.dao.courses() }.collectAsState(emptyList())
    val withMaps by remember { m.dao.mappedCourses() }.collectAsState(emptyList())
    val rounds by remember { m.dao.rounds() }.collectAsState(emptyList())
    var name by remember { mutableStateOf("") }
    var tee by remember { mutableStateOf("White") }
    var query by remember { mutableStateOf("") }
    var adding by remember { mutableStateOf(false) }
    // Your rough location, used only to list the nearest courses first.
    var here by remember { mutableStateOf<Location?>(null) }
    fun hasLocation() = PERMS.any { ctx.checkSelfPermission(it) == 0 }
    fun locate() {
        if (!hasLocation()) return
        val gps = LocationServices.getFusedLocationProviderClient(ctx)
        gps.lastLocation.addOnSuccessListener { if (it != null && here == null) here = it }
        gps.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, null).addOnSuccessListener { if (it != null) here = it }
    }
    val askLocation = rememberLauncherForActivityResult(RequestMultiplePermissions()) { locate() }
    LaunchedEffect(Unit) { locate() }
    fun km(c: Course): Float? {
        val h = here ?: return null; val la = c.lat ?: return null; val lo = c.lon ?: return null
        val out = FloatArray(1); Location.distanceBetween(h.latitude, h.longitude, la, lo, out); return out[0] / 1000
    }
    val mapped = remember(withMaps) { withMaps.toHashSet() }

    Column(Modifier.padding(start = 4.dp, top = 12.dp)) {
        Text("Fairway ON", style = MaterialTheme.typography.headlineLarge)
        Caption(if (m.importing) "Loading courses…" else "${courses.size} courses · Southern Ontario")
    }
    AnimatedVisibility(m.importing) { LinearProgressIndicator(Modifier.fillMaxWidth().clip(CircleShape)) }
    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
        shape = RoundedCornerShape(20.dp), placeholder = { Text("Find a course or town") },
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedContainerColor = LocalLook.current.glass, focusedContainerColor = LocalLook.current.glass))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Tees", Modifier.weight(1f).padding(start = 4.dp), style = MaterialTheme.typography.titleMedium)
        listOf("Blue", "White", "Red").forEach { Chip(tee == it, { tee = it }, { Text(it) }, Modifier.padding(start = 8.dp)) }
    }
    val words = query.trim().lowercase().split(" ").filter { it.isNotBlank() }
    val shown = courses
        .filter { c -> words.all { c.name.lowercase().contains(it) } }
        .sortedWith(compareBy<Course> { it.osmKey != null }.thenBy { km(it) ?: Float.MAX_VALUE }.thenBy { it.name })
        .take(if (words.isEmpty()) 12 else 40)
    Row(verticalAlignment = Alignment.CenterVertically) {
        SectionTitle(when { words.isNotEmpty() -> "${shown.size} found"; here != null -> "Nearest courses"; else -> "Courses" })
        Spacer(Modifier.weight(1f))
        if (!hasLocation() && words.isEmpty()) TextButton({ askLocation.launch(PERMS) }) { Text("Near me") }
    }
    shown.forEach { c ->
        val d = km(c)
        Glass(onClick = { m.start(c, tee) }, padding = 16.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(c.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Caption("${c.holes} holes · " + when {
                        c.id in mapped -> "some hole maps"
                        c.osmKey != null -> "add greens as you play"
                        else -> "your course"
                    })
                }
                if (d != null) Pill(if (d < 10) "%.1f km".format(d) else "${d.toInt()} km", Modifier.padding(start = 10.dp))
            }
        }
    }
    if (m.camera) Big("Swing Coach") { m.swings = true }
    if (rounds.isNotEmpty()) {
        SectionTitle("Past rounds")
        Glass(padding = 6.dp) {
            rounds.take(15).forEach { r ->
                val c = courses.find { it.id == r.courseId }?.name ?: ""
                TextButton({ m.open(r) }, Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth()) {
                        Text(c, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                        Caption("${java.text.DateFormat.getDateInstance().format(r.started)} · ${r.tee} tees")
                    }
                }
            }
        }
    }
    SectionTitle("Settings")
    Glass {
        ThemePicker(m)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Camera features", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Switch(m.camera, { m.enableCamera(it) })
        }
        TextButton({ adding = !adding }, contentPadding = PaddingValues(0.dp)) {
            Text(if (adding) "Cancel adding a course" else "Course not listed? Add it yourself") }
        AnimatedVisibility(adding) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true,
                    shape = RoundedCornerShape(16.dp), label = { Text("New course name") })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(9, 18).forEach { n ->
                        OutlinedButton({ m.create(name, n); name = ""; adding = false }, enabled = name.isNotBlank()) { Text("Add $n holes") } }
                }
            }
        }
    }
    Caption("Course maps © OpenStreetMap contributors", Modifier.padding(start = 4.dp))
}

@SuppressLint("MissingPermission")
@Composable fun Play(m: GolfModel, r: Round) {
    val ctx = LocalContext.current
    val gps = remember { LocationServices.getFusedLocationProviderClient(ctx) }
    val course by remember { m.dao.course(r.courseId) }.collectAsState(null)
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
            LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 6000).setMinUpdateDistanceMeters(3f).build(), cb, Looper.getMainLooper())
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

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton({ m.leave() }, contentPadding = PaddingValues(horizontal = 4.dp)) { Text("‹ Courses") }
                Spacer(Modifier.weight(1f))
                Caption(course?.name ?: "", Modifier.padding(end = 4.dp))
            }
            // The hole card slides left or right as you change holes.
            AnimatedContent(m.hole, transitionSpec = {
                val dir = if (targetState > initialState) 1 else -1
                (slideInHorizontally(tween(340, easing = FastOutSlowInEasing)) { dir * it / 4 } + fadeIn(tween(300))) togetherWith
                    (slideOutHorizontally(tween(260, easing = FastOutSlowInEasing)) { -dir * it / 4 } + fadeOut(tween(200)))
            }, label = "hole") { n ->
                val hh = holes.find { it.number == n } ?: return@AnimatedContent
                HoleCard(hh, holes.size, fix, m.theme)
            }
            GpsLine(granted, denied, fix, ::askLocation)
            if (m.saver) OutlinedButton({ m.fix = null; withFix { } }) { Text("Update distance") }
            here.lastOrNull()?.let { Caption("${yards(fix, it.lat, it.lon)} yd from your last ${it.club} shot", Modifier.padding(start = 4.dp)) }

            Glass {
                Stepper(if (score == null) "Score · not saved" else "Score", s.strokes, 1, 20) { put(s.copy(strokes = it)) }
                AnimatedVisibility(score == null) { OutlinedButton({ put(s) }) { Text("Save par (${h.par})") } }
                Stepper("Putts", s.putts.coerceAtMost(s.strokes - 1), 0, s.strokes - 1) { put(s.copy(putts = it)) }
                Stepper("Penalties", s.penalties, 0, s.strokes - 1) { put(s.copy(penalties = it)) }
                if (h.par > 3) Chip(s.fairway, { put(s.copy(fairway = !s.fairway)) }, { Text("Fairway hit") })
            }
            val total = scores.sumOf { it.strokes }
            // Holes without known par are excluded from relative-to-par and GIR statistics.
            val knownParScores = scores.mapNotNull { sc ->
                holes.find { it.number == sc.hole }?.par?.takeIf { it in 3..6 }?.let { sc to it }
            }
            val par = knownParScores.sumOf { it.second }
            val gir = knownParScores.count { (sc, holePar) -> sc.strokes - sc.putts <= holePar - 2 }
            Glass {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("$total", style = MaterialTheme.typography.headlineLarge)
                    Text("  ${if (knownParScores.isEmpty()) "" else "%+d".format(knownParScores.sumOf { it.first.strokes } - par)}", Modifier.padding(bottom = 5.dp),
                        style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.weight(1f))
                    Caption("${scores.size} of ${holes.size} holes" + if (knownParScores.size < scores.size) " · par unknown for ${scores.size - knownParScores.size}" else "", Modifier.padding(bottom = 6.dp))
                }
                Caption("${scores.sumOf { it.putts }} putts · $gir greens in regulation · ${scores.sumOf { it.penalties }} penalties")
            }
            Glass {
                TextButton({ mapping = !mapping }, contentPadding = PaddingValues(0.dp)) {
                    Text(if (mapping) "Done correcting this hole" else "Correct par or green position") }
                AnimatedVisibility(mapping) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Par", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            (3..5).forEach { p -> Chip(h.par == p, { m.io { setPar(h.courseId, h.number, p) } }, { Text("$p") }, Modifier.padding(start = 8.dp)) }
                        }
                        Caption("Stand on the green and tap where you are:")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("Front", "Center", "Back").forEach { spot ->
                                OutlinedButton({ withFix { f -> m.io { when (spot) {
                                    "Front" -> setFront(h.courseId, h.number, f.latitude, f.longitude)
                                    "Center" -> setCenter(h.courseId, h.number, f.latitude, f.longitude)
                                    else -> setBack(h.courseId, h.number, f.latitude, f.longitude) } }
                                    toast("$spot saved") } }) { Text(spot) }
                            }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Battery Saver", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    Switch(m.saver, { m.useSaver(it) })
                }
                ThemePicker(m)
                TextButton({ export.launch("round-${r.id}.csv") }, contentPadding = PaddingValues(0.dp)) { Text("Export round (CSV)") }
            }
        }
        // Thumb zone: the controls used on every shot and hole stay fixed here.
        Glass(padding = 12.dp) {
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                CLUBS.forEach { Chip(m.club == it, { m.club = it }, { Text(it) }, Modifier.padding(end = 8.dp)) } }
            Big(if (m.locating) "Getting GPS…" else "Record shot" + if (here.isEmpty()) "" else " · ${here.size}", enabled = !m.locating) {
                val club = m.club
                withFix { f -> m.io { add(Shot(roundId = r.id, hole = h.number, lat = f.latitude, lon = f.longitude, club = club)) } }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                FilledTonalButton({ m.goTo(m.hole - 1) }, enabled = m.hole > 1) { Text("‹ Prev") }
                Spacer(Modifier.weight(1f))
                TextButton({ here.lastOrNull()?.let { m.io { delete(it) } } }, enabled = here.isNotEmpty()) { Text("Undo") }
                if (m.camera) TextButton({ withFix { m.camAt = it } }) { Text("Film") }
                Spacer(Modifier.weight(1f))
                FilledTonalButton({ m.goTo(m.hole + 1) }, enabled = m.hole < holes.size) { Text("Next ›") }
            }
        }
    }
}

/** Hole number, par and length, the big distance to the green, and the hole map. */
@Composable fun HoleCard(h: Hole, of: Int, fix: Location?, theme: String) = Glass {
    // Hole length along the line of play (follows doglegs), from the bundled map.
    val length = remember(h.geo) { parseHole(h)?.line?.zipWithNext { a, b -> (b - a).getDistance() }?.sum() }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Hole ${h.number}", style = MaterialTheme.typography.headlineSmall)
        Caption("  of $of", Modifier.weight(1f))
        Pill("Par ${h.par}")
        length?.let { Pill("${Math.round(it * 1.09361f)} yd", Modifier.padding(start = 6.dp)) }
    }
    val dist = yards(fix, h.cLat, h.cLon)
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        // The number rolls gently as you walk.
        AnimatedContent(dist, transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(220)) }, label = "yards") {
            Text(it, style = MaterialTheme.typography.displayLarge)
        }
        Caption(when {
            h.cLat == null -> "Green not mapped yet. Use Correct par or green position."
            h.fLat != null || h.bLat != null -> "to centre · front ${yards(fix, h.fLat, h.fLon)} · back ${yards(fix, h.bLat, h.bLon)}"
            else -> "yards to the centre of the green"
        })
    }
    if (h.geo != null) {
        HoleMap(h, fix, theme, Modifier.fillMaxWidth().height(330.dp).clip(RoundedCornerShape(20.dp)))
        Text("© OpenStreetMap contributors", style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** GPS status as a coloured dot and accuracy, or the button to allow location. */
@Composable fun GpsLine(granted: Boolean, denied: Boolean, fix: Location?, ask: () -> Unit) {
    if (!granted) {
        Glass {
            Text(if (denied) "Fairway ON needs Precise location. In settings, tap Permissions > Location, " +
                "choose \"Allow only while using the app\" and turn on \"Use precise location\"."
                else "Allow precise location to see distances.", style = MaterialTheme.typography.bodyLarge)
            Big(if (denied) "Open settings" else "Allow precise location") { ask() }
        }
        return
    }
    val good = fix.good()
    Row(Modifier.padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(when {
            fix == null -> MaterialTheme.colorScheme.outline
            good -> Color(0xFF34C759)
            else -> Color(0xFFFFB020)
        }))
        Caption(if (fix == null) "  Waiting for GPS…" else "  GPS ±${fix.accuracy.toInt()} m" + if (good) "" else " · weak or old",
            Modifier.padding(start = 2.dp))
    }
}
