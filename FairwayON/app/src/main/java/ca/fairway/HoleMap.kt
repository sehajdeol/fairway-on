package ca.fairway

import android.location.Location
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** A hole's drawing in metres from the tee: x east, y north. */
class HoleShape(val line: List<Offset>, val shapes: List<Pair<Char, List<Offset>>>)

private const val M_LAT = 110540.0
private const val M_LON = 111320.0

/** Reads the geo JSON written by importCourses (integer 1e-5 degree deltas, the first from the tee). */
fun parseHole(h: Hole): HoleShape? {
    val geo = h.geo ?: return null; val tLat = h.tLat ?: return null; val tLon = h.tLon ?: return null
    return runCatching {
        val o = JSONObject(geo)
        val la0 = (tLat * 1e5).roundToInt(); val lo0 = (tLon * 1e5).roundToInt()
        val k = cos(Math.toRadians(tLat))
        fun pts(a: JSONArray): List<Offset> {
            var la = la0; var lo = lo0
            return (0 until a.length() / 2).map { i ->
                la += a.getInt(2 * i); lo += a.getInt(2 * i + 1)
                Offset(((lo - lo0) / 1e5 * M_LON * k).toFloat(), ((la - la0) / 1e5 * M_LAT).toFloat())
            }
        }
        val s = o.getJSONArray("s")
        HoleShape(pts(o.getJSONArray("l")), (0 until s.length()).map { i ->
            val e = s.getJSONObject(i); e.getString("k")[0] to pts(e.getJSONArray("p")) })
    }.getOrNull()
}

/** Metres from the tee to a point, in the same frame as HoleShape. */
fun local(h: Hole, lat: Double, lon: Double): Offset {
    val tLat = h.tLat ?: 0.0; val tLon = h.tLon ?: 0.0
    return Offset(((lon - tLon) * M_LON * cos(Math.toRadians(tLat))).toFloat(), ((lat - tLat) * M_LAT).toFloat())
}

class MapColors(val rough: Color, val fairway: Color, val green: Color, val bunker: Color, val water: Color,
    val tee: Color, val outline: Color?, val line: Color, val pin: Color, val you: Color)

fun mapColors(theme: String) = when (theme) {
    "Dark" -> MapColors(Color(0xFF16231A), Color(0xFF2F5E35), Color(0xFF4C9A52), Color(0xFF9C8C62),
        Color(0xFF2B5C8A), Color(0xFF3D7344), null, Color(0x99FFFFFF), Color.White, Color(0xFF64B5F6))
    // Neon: bright outlines on near-black so every shape stands out in full sun.
    "Neon" -> MapColors(Color(0xFF0A0612), Color(0x3300F0E0), Color(0xFFFF2E97), Color(0x66C04BFF),
        Color(0x553D7BFF), Color(0x5500F0E0), Color(0xFF00F0E0), Color(0xCCFFFFFF), Color.White, Color(0xFFFFF200))
    else -> MapColors(Color(0xFFDCEBD3), Color(0xFF9CCB86), Color(0xFF5DB45A), Color(0xFFEADBAA),
        Color(0xFF8CC0EA), Color(0xFF86BF73), null, Color(0xCCFFFFFF), Color(0xFF1B1B1B), Color(0xFF1565C0))
}

/**
 * Draws the hole from the tee (bottom) to the green (top): fairway, green, bunkers, water and tees,
 * the line of play, the green centre, and you, when you are on this hole.
 */
@Composable fun HoleMap(h: Hole, fix: Location?, theme: String, modifier: Modifier) {
    val shape = remember(h.geo, h.tLat) { parseHole(h) } ?: return
    val c = remember(theme) { mapColors(theme) }
    val green = if (h.cLat != null && h.cLon != null) local(h, h.cLat, h.cLon) else shape.line.lastOrNull() ?: return
    val you = fix?.let { local(h, it.latitude, it.longitude) }
    // Cache the static course geometry after rotation. Only the player's dot changes as GPS moves.
    val rotated = remember(shape, green) {
        val a = atan2(green.x.toDouble(), green.y.toDouble())
        val ca = cos(a).toFloat(); val sa = sin(a).toFloat()
        fun turn(p: Offset) = Offset(p.x * ca - p.y * sa, p.x * sa + p.y * ca)
        Triple(shape.line.map(::turn), shape.shapes.map { it.first to it.second.map(::turn) }, turn(green))
    }
    val line = rotated.first
    val shapes = rotated.second
    val g = rotated.third
    val me = you?.let { p ->
        val a = atan2(green.x.toDouble(), green.y.toDouble())
        val ca = cos(a).toFloat(); val sa = sin(a).toFloat()
        Offset(p.x * ca - p.y * sa, p.x * sa + p.y * ca)
    }
    Canvas(modifier) {
        // Frame: the line of play plus at least 55 m either side, 20 m behind the tee and 30 m past the green.
        // Include every polygon vertex in the framing so doglegs, bunkers and water don't clip.
        val pts = line + shapes.flatMap { it.second } + g + Offset.Zero
        val minX = min(pts.minOf { it.x }, -45f) - 10f; val maxX = max(pts.maxOf { it.x }, 45f) + 10f
        val minY = pts.minOf { it.y } - 20f; val maxY = pts.maxOf { it.y } + 30f
        val scale = min(size.width / (maxX - minX), size.height / (maxY - minY))
        val ox = size.width / 2 - (minX + maxX) / 2 * scale
        val oy = (size.height - (maxY - minY) * scale) / 2
        fun s(p: Offset) = Offset(ox + p.x * scale, size.height - oy - (p.y - minY) * scale)
        fun path(p: List<Offset>, close: Boolean) = Path().apply {
            p.firstOrNull()?.let { moveTo(s(it).x, s(it).y) }; p.drop(1).forEach { lineTo(s(it).x, s(it).y) }
            if (close) close()
        }
        val px = density
        drawRect(c.rough)
        clipRect {
            for (kind in "wftgb") for ((k, p) in shapes) if (k == kind && p.size >= 3) {
                val fill = when (k) { 'w' -> c.water; 'f' -> c.fairway; 't' -> c.tee; 'g' -> c.green; else -> c.bunker }
                val pp = path(p, true)
                drawPath(pp, fill)
                c.outline?.let {
                    drawPath(pp, when (k) { 'g' -> Color.White; 'b' -> Color(0xFFC04BFF); 'w' -> Color(0xFF3D7BFF); else -> it },
                        style = Stroke(1.5f * px))
                }
            }
            drawPath(path(line, false), c.line,
                style = Stroke(1.5f * px, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6 * px, 5 * px))))
            drawCircle(c.pin, 5 * px, s(g)); drawCircle(c.rough, 2 * px, s(g))
            // You are drawn only when near this hole (within 150 m of the drawn area), with a line to the green centre.
            if (me != null && me.x in (minX - 150)..(maxX + 150) && me.y in (minY - 150)..(maxY + 150)) {
                val p = s(Offset(me.x.coerceIn(minX, maxX), me.y.coerceIn(minY, maxY)))
                drawLine(c.you, p, s(g), 2 * px)
                drawCircle(Color.White, 8 * px, p); drawCircle(c.you, 6 * px, p)
            }
        }
    }
}
