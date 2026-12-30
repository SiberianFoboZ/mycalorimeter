package app.mycalorimeter

import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

private fun SupportSQLiteDatabase.each(query: String, validate: Cursor.() -> Unit) {
    query(query).use { rows -> while (rows.moveToNext()) rows.validate() }
}

private fun SupportSQLiteDatabase.count(table: String) = query("SELECT COUNT(*) FROM $table").use {
    check(it.moveToFirst())
    it.getInt(0)
}

private fun Cursor.text(key: String) = getString(getColumnIndexOrThrow(key))
private fun Cursor.number(key: String) = getLong(getColumnIndexOrThrow(key))
private fun Cursor.missing(key: String) = isNull(getColumnIndexOrThrow(key))
private fun Cursor.flag(key: String) = number(key).also { require(it in 0L..1L) } == 1L
private fun Cursor.day(key: String) {
    val value = text(key)
    require(value.length == 10 && LocalDate.parse(value).toString() == value)
}
private fun Cursor.quantity(key: String, zero: Boolean = false) {
    val raw = text(key)
    require(raw == raw.trim() && ',' !in raw)
    require(if (zero) decimal(raw) != null else positive(raw) != null)
}

private fun Cursor.productUnit() {
    require(supportsUnit(text("basis"),text("unit"),text("servingG"),text("servingMl"),text("mass")))
}

internal fun validateBackup(sql: SupportSQLiteDatabase): BackupSummary {
    sql.query("PRAGMA foreign_key_check").use { require(!it.moveToFirst()) }
    require(sql.count("diary_settings") == 1)
    sql.each("SELECT * FROM diary_settings") {
        require(number("id") == 1L && number("theme") in 0L..2L)
        ZoneId.of(text("zone"))
    }
    sql.each("SELECT * FROM calculator_profile") {
        require(number("id") == 1L && number("age") in 19L..78L)
        quantity("height")
        Sex.valueOf(text("sex"))
        ActivityLevel.valueOf(text("activity"))
    }
    val ids = HashSet<String>()
    for (table in listOf("goal","measurement","product","product_version","Recipe","recipe_version",
            "portion","diary_entry","meal_template","template_line","diary_operation")) {
        sql.each("SELECT id FROM $table") {
            val id = text("id")
            require(UUID.fromString(id).toString() == id && ids.add(id))
        }
    }
    sql.each("SELECT * FROM goal") {
        day("effectiveDay")
        val off = GoalSource.valueOf(text("source")) == GoalSource.OFF
        require(if (off) missing("kcal") else number("kcal") in 1L..Int.MAX_VALUE.toLong())
    }
    sql.each("SELECT * FROM measurement") {
        day("localDay")
        val kind = text("kind")
        require(kind in setOf("weight","waist","chest","hips","fat"))
        quantity("reading",kind == "fat")
        if (kind == "fat") require(text("reading").toBigDecimal() <= 100.toBigDecimal())
    }
    // Current-version pointers and the undo history have extra ownership constraints.
    val violations = listOf(
        "SELECT 1 FROM product_version GROUP BY productId,revision HAVING COUNT(*)>1",
        "SELECT 1 FROM product p JOIN product_version v ON p.currentVersion=v.id WHERE v.revision<>(SELECT MAX(revision) FROM product_version WHERE productId=p.id)",
        "SELECT 1 FROM product p WHERE NOT EXISTS (SELECT 1 FROM product_version v WHERE v.productId=p.id AND v.id=p.currentVersion)",
        "SELECT 1 FROM Recipe r WHERE NOT EXISTS (SELECT 1 FROM recipe_version v WHERE v.recipeId=r.id AND v.id=r.currentId)",
        "SELECT 1 FROM recipe_version b WHERE NOT EXISTS (SELECT 1 FROM Ingredient i WHERE i.batchId=b.id)",
        "SELECT 1 FROM meal_template m WHERE NOT EXISTS (SELECT 1 FROM template_line t WHERE t.templateId=m.id)",
        "SELECT 1 FROM diary_operation o WHERE NOT EXISTS (SELECT 1 FROM operation_line s WHERE s.operationId=o.id AND s.after=1)",
        "SELECT 1 FROM operation_line s JOIN diary_operation o ON s.operationId=o.id WHERE o.day<>s.localDay",
        "SELECT 1 FROM operation_line s WHERE s.after=0 AND NOT EXISTS (SELECT 1 FROM operation_line a WHERE a.operationId=s.operationId AND a.meal=s.meal AND a.after=1)",
        "SELECT 1 FROM template_line GROUP BY templateId,position HAVING COUNT(*)>1"
    )
    for (query in violations) sql.query(query).use { require(!it.moveToFirst()) }
    sql.each("SELECT archived FROM product") { flag("archived") }
    sql.each("SELECT * FROM product_version") {
        require(number("revision") in 1L until Int.MAX_VALUE.toLong())
        for (field in listOf("servingG","servingMl")) if (!missing(field)) quantity(field)
        require(text("name").isNotBlank() && text("basis") in setOf("100g","100ml","serving"))
        quantity("kcal",true)
        for (field in listOf("protein","fat","carbs")) if (!missing(field)) quantity(field,true)
        val approximate = flag("approximate")
        if (!missing("mass")) {
            require(supportsUnit(text("basis"),"piece",text("servingG"),text("servingMl"),text("mass")))
            quantity("mass")
        } else require(!approximate && missing("count"))
        if (!missing("count")) require(approximate && number("count") in 1L..Int.MAX_VALUE.toLong())
    }
    sql.each("SELECT * FROM Recipe") {
        require(text("name").isNotBlank())
        flag("archived")
    }
    sql.each("SELECT * FROM recipe_version") {
        require(number("number") in 1L until Int.MAX_VALUE.toLong())
        require(!missing("grams") || !missing("servings"))
        if (!missing("grams")) quantity("grams")
        if (!missing("servings")) quantity("servings")
    }
    sql.each("SELECT i.*,v.mass,v.basis,v.servingG,v.servingMl FROM Ingredient i JOIN product_version v ON i.productVersionId=v.id") {
        require(number("position") >= 0)
        quantity("amount")
        productUnit()
    }
    sql.each("""SELECT p.*,v.mass,v.basis,v.servingG,v.servingMl,b.grams,b.servings FROM portion p
        LEFT JOIN product_version v ON p.versionId=v.id LEFT JOIN recipe_version b ON p.batchId=b.id""") {
        require(text("name").isNotBlank())
        quantity("amount")
        when {
            !missing("versionId") -> {
                require(missing("batchId") && missing("estimate"))
                productUnit()
            }
            !missing("batchId") -> {
                require(missing("estimate"))
                require((text("unit") == "g" && !missing("grams")) ||
                    (text("unit") == "serving" && !missing("servings")))
            }
            else -> {
                require(text("unit") == "serving")
                if (!missing("estimate")) quantity("estimate",true)
            }
        }
    }
    sql.each("SELECT * FROM meal_template") { require(text("name").isNotBlank()) }
    sql.each("SELECT * FROM template_line") { require(text("meal") in meals && number("position") >= 0) }
    sql.each("SELECT * FROM diary_operation") {
        day("day")
        flag("replace")
        flag("undone")
    }
    sql.each("SELECT * FROM operation_line") {
        flag("after")
        require(UUID.fromString(text("id")).toString() == text("id"))
    }
    sql.each("SELECT localDay,meal FROM diary_entry UNION ALL SELECT localDay,meal FROM operation_line") {
        day("localDay")
        require(text("meal") in meals)
    }
    return sql.query("SELECT COUNT(*),MIN(localDay),MAX(localDay) FROM diary_entry").use {
        check(it.moveToFirst())
        BackupSummary(it.getInt(0),it.getString(1),it.getString(2),sql.count("product"),
            sql.count("Recipe"),sql.count("measurement"),sql.count("meal_template"),sql.count("goal"))
    }
}
