package ar.edu.anden

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.GET
import java.io.IOException

/** Modelo de la app: solo existe si pasó la validación. Es lo que se guarda y se muestra. */
data class Robot(val id: String, val sector: String, val battery: Int)

/** DTO: refleja el JSON tal como llega. Todo anulable porque es entrada externa. */
data class RobotDto(val id: String?, val sector: String?, val battery: Int?)

interface FleetApi {
    /** Cuerpo crudo: el parseo lo hace el Repository para distinguir red, HTTP y formato. */
    @GET("fleet") suspend fun read(): Response<ResponseBody>
}

/** Resultado de validar una ronda completa. */
sealed interface RoundValidation {
    data class Valid(val robots: List<Robot>) : RoundValidation
    data class Invalid(val reason: String) : RoundValidation
}

/** Reglas de integridad de la ronda. Kotlin puro: se prueba sin dispositivo. */
object RoundValidator {
    fun validate(items: List<RobotDto?>): RoundValidation {
        val robots = ArrayList<Robot>(items.size)
        val ids = HashSet<String>()
        items.forEachIndexed { index, dto ->
            val id = dto?.id?.trim()
            if (id.isNullOrEmpty()) return RoundValidation.Invalid("el registro ${index + 1} no tiene id")
            val sector = dto.sector?.trim()
            if (sector.isNullOrEmpty()) return RoundValidation.Invalid("$id no informa sector")
            val battery = dto.battery ?: return RoundValidation.Invalid("$id no informa batería")
            if (battery !in 0..100) return RoundValidation.Invalid("$id informa batería $battery % (fuera de 0..100)")
            if (!ids.add(id)) return RoundValidation.Invalid("$id aparece repetido")
            robots += Robot(id, sector, battery)
        }
        return RoundValidation.Valid(robots)
    }
}

/** Qué pasó al pedir una ronda nueva. Cada caso es distinto para el operador. */
sealed interface RefreshOutcome {
    data class Accepted(val count: Int) : RefreshOutcome
    data class Rejected(val reason: String) : RefreshOutcome
    data object NoConnection : RefreshOutcome
    data class HttpError(val code: Int) : RefreshOutcome
    data object BadFormat : RefreshOutcome
}

/** Consigna 1: "menos de 30 %" (29 entra, 30 no). */
const val LOW_BATTERY_THRESHOLD = 30

/** Lo que la pantalla necesita de la copia local: la ronda completa y lo que se lista. */
data class FleetSnapshot(val all: List<Robot>, val visible: List<Robot>)

class FleetStore(context: Context) : SQLiteOpenHelper(context, "anden.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE fleet(id TEXT PRIMARY KEY, sector TEXT NOT NULL, battery INTEGER NOT NULL)")
        db.execSQL("INSERT INTO fleet VALUES ('DEMO-01','Taller (muestra)',68)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    /**
     * Ronda completa + vista filtrada, leídas en la misma transacción para que sean coherentes.
     * El filtro se resuelve en SQL, no en Kotlin.
     */
    fun snapshot(lowBatteryOnly: Boolean): FleetSnapshot {
        val db = readableDatabase
        db.beginTransactionNonExclusive()
        try {
            val all = query(db, "SELECT id,sector,battery FROM fleet ORDER BY id")
            val visible = if (lowBatteryOnly) {
                query(db, "SELECT id,sector,battery FROM fleet WHERE battery < $LOW_BATTERY_THRESHOLD ORDER BY id")
            } else all
            db.setTransactionSuccessful()
            return FleetSnapshot(all, visible)
        } finally {
            db.endTransaction()
        }
    }

    private fun query(db: SQLiteDatabase, sql: String): List<Robot> = db.rawQuery(sql, null).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(Robot(cursor.getString(0), cursor.getString(1), cursor.getInt(2)))
        }
    }

    /** Reemplaza la ronda completa en una transacción: todo o nada. */
    fun replace(rows: List<Robot>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("fleet", null, null)
            rows.forEach { robot ->
                val values = ContentValues().apply {
                    put("id", robot.id)
                    put("sector", robot.sector)
                    put("battery", robot.battery)
                }
                db.insertOrThrow("fleet", null, values)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
}

/** Única puerta a los datos. Recibe sus dependencias (singletons de AppContainer). */
class FleetRepository(
    private val api: FleetApi,
    private val store: FleetStore,
    private val gson: Gson
) {
    private val listType = object : TypeToken<List<RobotDto?>>() {}.type

    suspend fun snapshot(lowBatteryOnly: Boolean): FleetSnapshot =
        withContext(Dispatchers.IO) { store.snapshot(lowBatteryOnly) }

    /**
     * Pide la ronda, la valida completa y solo si es válida reemplaza la copia local.
     * Si falla cualquier paso, la base no se toca: se conserva la última copia válida.
     */
    suspend fun refresh(): RefreshOutcome = withContext(Dispatchers.IO) {
        // 1) Red: solo acá una IOException significa "sin conexión".
        val text = try {
            val response = api.read()
            if (!response.isSuccessful) return@withContext RefreshOutcome.HttpError(response.code())
            response.body()?.string() ?: return@withContext RefreshOutcome.BadFormat
        } catch (e: IOException) {
            return@withContext RefreshOutcome.NoConnection
        }
        // 2) Formato: cualquier fallo al interpretar el JSON es un error de parseo, no de red.
        val items: List<RobotDto?> = try {
            gson.fromJson<List<RobotDto?>>(text, listType) ?: return@withContext RefreshOutcome.BadFormat
        } catch (e: RuntimeException) {
            return@withContext RefreshOutcome.BadFormat
        }
        // 3) Integridad: la ronda se acepta o se rechaza entera.
        when (val result = RoundValidator.validate(items)) {
            is RoundValidation.Invalid -> RefreshOutcome.Rejected(result.reason)
            is RoundValidation.Valid -> {
                store.replace(result.robots)
                RefreshOutcome.Accepted(result.robots.size)
            }
        }
    }
}
