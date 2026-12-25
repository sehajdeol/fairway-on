package ca.fairway

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** osmKey is set for courses that came with the app (from OpenStreetMap); lat/lon is the course's centre. */
@Entity data class Course(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String, val holes: Int,
    val osmKey: String? = null, val lat: Double? = null, val lon: Double? = null)
/** tLat/tLon is the tee; geo holds the hole's drawing (hole line and shapes) as JSON, see HoleMap. */
@Entity(primaryKeys = ["courseId", "number"]) data class Hole(
    val courseId: Long, val number: Int, val par: Int = 4,
    val fLat: Double? = null, val fLon: Double? = null,
    val cLat: Double? = null, val cLon: Double? = null,
    val bLat: Double? = null, val bLon: Double? = null,
    val tLat: Double? = null, val tLon: Double? = null, val geo: String? = null)
@Entity data class Round(@PrimaryKey(autoGenerate = true) val id: Long = 0, val courseId: Long,
    val tee: String, val started: Long = System.currentTimeMillis())
@Entity(primaryKeys = ["roundId", "hole"]) data class Score(val roundId: Long, val hole: Int,
    val strokes: Int, val putts: Int = 2, val penalties: Int = 0, val fairway: Boolean = false)
@Entity data class Shot(@PrimaryKey(autoGenerate = true) val id: Long = 0, val roundId: Long,
    val hole: Int, val lat: Double, val lon: Double, val club: String, val time: Long = System.currentTimeMillis())

@Dao interface GolfDao {
    @Query("SELECT * FROM Course ORDER BY name") fun courses(): Flow<List<Course>>
    @Query("SELECT * FROM Course WHERE id = :id") fun course(id: Long): Flow<Course?>
    @Query("SELECT * FROM Round ORDER BY started DESC") fun rounds(): Flow<List<Round>>
    @Query("SELECT * FROM Hole WHERE courseId = :id ORDER BY number") fun holes(id: Long): Flow<List<Hole>>
    @Query("SELECT * FROM Score WHERE roundId = :id ORDER BY hole") fun scores(id: Long): Flow<List<Score>>
    @Query("SELECT * FROM Shot WHERE roundId = :id ORDER BY time") fun shots(id: Long): Flow<List<Shot>>
    @Query("SELECT * FROM Round WHERE id = :id") suspend fun findRound(id: Long): Round?
    @Query("SELECT osmKey FROM Course WHERE osmKey IS NOT NULL") suspend fun osmKeys(): List<String>
    @Query("SELECT DISTINCT courseId FROM Hole WHERE geo IS NOT NULL") fun mappedCourses(): Flow<List<Long>>
    @Insert suspend fun add(c: Course): Long
    @Insert suspend fun add(h: List<Hole>)
    @Insert suspend fun add(r: Round): Long
    @Insert suspend fun add(s: Shot)
    // Each green point and the par are saved on their own, so a slow GPS fix never overwrites another change.
    @Query("UPDATE Hole SET par = :par WHERE courseId = :c AND number = :n") suspend fun setPar(c: Long, n: Int, par: Int)
    @Query("UPDATE Hole SET fLat = :lat, fLon = :lon WHERE courseId = :c AND number = :n") suspend fun setFront(c: Long, n: Int, lat: Double, lon: Double)
    @Query("UPDATE Hole SET cLat = :lat, cLon = :lon WHERE courseId = :c AND number = :n") suspend fun setCenter(c: Long, n: Int, lat: Double, lon: Double)
    @Query("UPDATE Hole SET bLat = :lat, bLon = :lon WHERE courseId = :c AND number = :n") suspend fun setBack(c: Long, n: Int, lat: Double, lon: Double)
    @Upsert suspend fun save(s: Score)
    @Delete suspend fun delete(s: Shot)
}

/** Version 2 adds the bundled-course columns. Existing courses, rounds and scores are kept. */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        listOf("Course ADD COLUMN osmKey TEXT", "Course ADD COLUMN lat REAL", "Course ADD COLUMN lon REAL",
            "Hole ADD COLUMN tLat REAL", "Hole ADD COLUMN tLon REAL", "Hole ADD COLUMN geo TEXT")
            .forEach { db.execSQL("ALTER TABLE $it") }
    }
}

@Database(entities = [Course::class, Hole::class, Round::class, Score::class, Shot::class], version = 2, exportSchema = true)
// Schemas are written to app/schemas. When a table changes, raise version and add a Migration
// (like MIGRATION_1_2) so existing rounds are kept.
abstract class Db : RoomDatabase() {
    abstract fun dao(): GolfDao
    companion object {
        @Volatile private var db: Db? = null
        fun get(c: Context) = db ?: synchronized(this) {
            db ?: Room.databaseBuilder(c.applicationContext, Db::class.java, "golf.db")
                .addMigrations(MIGRATION_1_2).build().also { db = it }
        }
    }
}

/** Bump when assets/courses.json is regenerated, so new courses are added on the next launch. */
const val COURSE_DATA_VERSION = 1

/**
 * Adds the courses bundled in assets/courses.json (built from OpenStreetMap) that are not in the database yet.
 * Courses already there are left alone, so pars or greens you corrected are kept.
 * File format: coordinates are integers in 1e-5 degrees; "t" is the tee, "c" the green centre,
 * "l" and each shape's "p" are deltas (first one from the tee). "N" is how many holes to create.
 */
suspend fun importCourses(ctx: Context, db: Db) = withContext(Dispatchers.IO) {
    val root = JSONObject(ctx.assets.open("courses.json").bufferedReader().use { it.readText() })
    val dao = db.dao()
    val have = dao.osmKeys().toHashSet()
    val list = root.getJSONArray("courses")
    db.withTransaction {
        for (i in 0 until list.length()) {
            val c = list.getJSONObject(i)
            val key = c.getString("k")
            if (key in have) continue
            val total = c.getInt("N")
            val id = dao.add(Course(name = c.getString("n"), holes = total, osmKey = key,
                lat = c.getInt("la") / 1e5, lon = c.getInt("lo") / 1e5))
            val mapped = HashMap<Int, JSONObject>()
            val hs = c.getJSONArray("h")
            for (j in 0 until hs.length()) hs.getJSONObject(j).let { mapped[it.getInt("n")] = it }
            dao.add((1..total).map { n ->
                val h = mapped[n] ?: return@map Hole(id, n)
                val t = h.getJSONArray("t"); val g = h.getJSONArray("c")
                Hole(id, n, par = h.optInt("p", 4).takeIf { it in 3..6 } ?: 4,
                    cLat = g.getInt(0) / 1e5, cLon = g.getInt(1) / 1e5,
                    tLat = t.getInt(0) / 1e5, tLon = t.getInt(1) / 1e5,
                    geo = JSONObject().put("l", h.getJSONArray("l")).put("s", h.getJSONArray("s")).toString())
            })
        }
    }
}
