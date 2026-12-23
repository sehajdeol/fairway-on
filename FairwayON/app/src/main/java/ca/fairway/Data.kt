package ca.fairway

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity data class Course(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String, val holes: Int)
@Entity(primaryKeys = ["courseId", "number"]) data class Hole(
    val courseId: Long, val number: Int, val par: Int = 4,
    val fLat: Double? = null, val fLon: Double? = null,
    val cLat: Double? = null, val cLon: Double? = null,
    val bLat: Double? = null, val bLon: Double? = null)
@Entity data class Round(@PrimaryKey(autoGenerate = true) val id: Long = 0, val courseId: Long,
    val tee: String, val started: Long = System.currentTimeMillis())
@Entity(primaryKeys = ["roundId", "hole"]) data class Score(val roundId: Long, val hole: Int,
    val strokes: Int, val putts: Int = 2, val penalties: Int = 0, val fairway: Boolean = false)
@Entity data class Shot(@PrimaryKey(autoGenerate = true) val id: Long = 0, val roundId: Long,
    val hole: Int, val lat: Double, val lon: Double, val club: String, val time: Long = System.currentTimeMillis())

@Dao interface GolfDao {
    @Query("SELECT * FROM Course ORDER BY name") fun courses(): Flow<List<Course>>
    @Query("SELECT * FROM Round ORDER BY started DESC") fun rounds(): Flow<List<Round>>
    @Query("SELECT * FROM Hole WHERE courseId = :id ORDER BY number") fun holes(id: Long): Flow<List<Hole>>
    @Query("SELECT * FROM Score WHERE roundId = :id ORDER BY hole") fun scores(id: Long): Flow<List<Score>>
    @Query("SELECT * FROM Shot WHERE roundId = :id ORDER BY time") fun shots(id: Long): Flow<List<Shot>>
    @Query("SELECT * FROM Round WHERE id = :id") suspend fun findRound(id: Long): Round?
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

@Database(entities = [Course::class, Hole::class, Round::class, Score::class, Shot::class], version = 1, exportSchema = true)
// Schemas are written to app/schemas. When a table changes, raise version and add
// autoMigrations = [AutoMigration(from = 1, to = 2)] so existing rounds are kept.
abstract class Db : RoomDatabase() {
    abstract fun dao(): GolfDao
    companion object {
        @Volatile private var db: Db? = null
        fun get(c: Context) = db ?: synchronized(this) {
            db ?: Room.databaseBuilder(c.applicationContext, Db::class.java, "golf.db").build().also { db = it }
        }
    }
}
