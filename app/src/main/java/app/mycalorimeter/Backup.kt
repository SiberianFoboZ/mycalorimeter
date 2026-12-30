package app.mycalorimeter

import android.content.Context
import android.database.Cursor
import android.util.JsonReader
import android.util.JsonToken
import android.util.JsonWriter
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import java.io.Closeable
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.util.concurrent.Callable

private const val FORMAT = "MyCalorimeter"
private const val VERSION = 2
private val addedInV2 = mapOf(
    "product" to mapOf("archived" to 0L),
    "product_version" to mapOf("revision" to 1L,"servingG" to null,"servingMl" to null)
)

// Only these application tables are portable. Names and columns always come from
// the application, never from SQL or identifiers supplied by the file.
private val tables = listOf("diary_settings", "calculator_profile", "goal", "measurement",
    "product", "product_version", "Recipe", "recipe_version", "Ingredient", "portion",
    "diary_entry", "meal_template", "template_line", "diary_operation", "operation_line")

data class BackupSummary(val count: Int, val first: String?, val last: String?,
                         val products: Int, val recipes: Int, val measurements: Int,
                         val templates: Int, val goals: Int)

class PreparedBackup internal constructor(internal val database: AppDatabase,
                                         val summary: BackupSummary) : Closeable {
    override fun close() = database.close()
}

private fun SupportSQLiteDatabase.columns(table: String): Map<String,Boolean> =
    query("PRAGMA table_info($table)").use { cursor ->
        buildMap {
            while (cursor.moveToNext()) put(cursor.getString(1),cursor.getString(2) == "INTEGER")
        }
    }

private fun SupportSQLiteDatabase.insertRows(table: String, columns: Set<String>,
                                             read: () -> Array<Any?>?) {
    val names = columns.joinToString { "`$it`" }
    val placeholders = columns.joinToString { "?" }
    compileStatement("INSERT INTO $table ($names) VALUES ($placeholders)").use { statement ->
        while (true) {
            val row = read() ?: break
            row.forEachIndexed { index, value ->
                when (value) {
                    null -> statement.bindNull(index+1)
                    is Long -> statement.bindLong(index+1,value)
                    is String -> statement.bindString(index+1,value)
                    else -> error("Invalid column type")
                }
            }
            statement.executeInsert()
        }
    }
}

private fun Cursor.cell(index: Int): Any? = when (getType(index)) {
    Cursor.FIELD_TYPE_NULL -> null
    Cursor.FIELD_TYPE_INTEGER -> getLong(index)
    Cursor.FIELD_TYPE_STRING -> getString(index)
    else -> error("Invalid SQLite value")
}

fun exportBackup(db: AppDatabase, stream: OutputStream) {
    JsonWriter(stream.bufferedWriter(Charsets.UTF_8)).use { json ->
        json.beginObject().name("format").value(FORMAT).name("version").value(VERSION.toLong())
        json.name("tables").beginObject()
        db.runInTransaction(Runnable {
            val sql = db.openHelper.writableDatabase
            for (table in tables) {
                json.name(table).beginArray()
                sql.query("SELECT * FROM $table ORDER BY rowid").use { rows ->
                    val names = rows.columnNames
                    while (rows.moveToNext()) {
                        json.beginObject()
                        names.forEachIndexed { i,name ->
                            json.name(name)
                            when (val value = rows.cell(i)) {
                                is Long -> json.value(value)
                                is String -> json.value(value)
                                null -> json.nullValue()
                            }
                        }
                        json.endObject()
                    }
                }
                json.endArray()
            }
        })
        json.endObject().endObject()
    }
}

private fun JsonReader.stringValue(): String {
    require(peek() == JsonToken.STRING)
    return nextString()
}

private fun JsonReader.integerValue(): Long {
    require(peek() == JsonToken.NUMBER)
    return nextString().toLong()
}

private fun JsonReader.readTable(sql: SupportSQLiteDatabase, table: String, formats: MutableSet<Long>) {
    val columns = sql.columns(table)
    beginArray()
    sql.insertRows(table,columns.keys) {
        if (!hasNext()) null else {
            beginObject()
            val fields = mutableMapOf<String,Any?>()
            while (hasNext()) {
                val name = nextName()
                require(name in columns && name !in fields)
                fields[name] = when {
                    peek() == JsonToken.NULL -> { nextNull(); null }
                    columns.getValue(name) -> integerValue()
                    else -> stringValue()
                }
            }
            endObject()
            addedInV2[table]?.let { defaults ->
                if (defaults.keys.none { it in fields }) {
                    formats.add(1L)
                    fields.putAll(defaults)
                } else formats.add(2L)
            }
            require(fields.size == columns.size)
            columns.keys.map { fields[it] }.toTypedArray()
        }
    }
    endArray()
}

private fun JsonReader.readFile(sql: SupportSQLiteDatabase) {
    val seen = mutableSetOf<String>()
    val formats = mutableSetOf<Long>()
    beginObject()
    while (hasNext()) {
        val key = nextName()
        require(seen.add(key))
        when (key) {
            "format" -> require(stringValue() == FORMAT)
            "version" -> formats.add(integerValue().also { require(it in 1L..VERSION.toLong()) })
            "tables" -> {
                val remaining = tables.toMutableSet()
                beginObject()
                while (hasNext()) {
                    val table = nextName()
                    require(remaining.remove(table))
                    readTable(sql,table,formats)
                }
                endObject()
                require(remaining.isEmpty())
            }
            else -> error("Unknown key")
        }
    }
    endObject()
    require(seen.size == 3 && formats.size == 1 && peek() == JsonToken.END_DOCUMENT)
}

// The preview owns the exact validated rows. A provider changing the original
// file between preview and confirmation cannot change what is restored.
fun prepareBackup(context: Context, stream: InputStream): PreparedBackup {
    val stage = Room.inMemoryDatabaseBuilder(context,AppDatabase::class.java).build()
    try {
        val summary = JsonReader(InputStreamReader(stream,Charsets.UTF_8.newDecoder())).use { reader ->
            stage.runInTransaction(Callable {
                val sql = stage.openHelper.writableDatabase
                sql.execSQL("PRAGMA defer_foreign_keys=ON")
                reader.readFile(sql)
                validateBackup(sql)
            })
        }
        return PreparedBackup(stage,summary)
    } catch (failure: Throwable) {
        stage.close()
        throw failure
    }
}

fun restoreBackup(db: AppDatabase, prepared: PreparedBackup) {
    val source = prepared.database.openHelper.readableDatabase
    db.runInTransaction(Runnable {
        val target = db.openHelper.writableDatabase
        for (table in tables.asReversed()) target.execSQL("DELETE FROM $table")
        for (table in tables) {
            source.query("SELECT * FROM $table ORDER BY rowid").use { rows ->
                target.insertRows(table,rows.columnNames.toSet()) {
                    if (rows.moveToNext()) Array(rows.columnCount) { rows.cell(it) } else null
                }
            }
        }
        check(validateBackup(target) == prepared.summary)
    })
}
