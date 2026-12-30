"""Check the SQL emitted by Room and the diary queries against desktop SQLite."""
import json
from pathlib import Path
import re
import sqlite3
from tempfile import TemporaryDirectory
from contextlib import closing

app = Path(__file__).resolve().parents[1] / "app"
database = json.loads((app / "schemas/app.mycalorimeter.AppDatabase/1.json").read_text())["database"]
source = (app / "src/main/java/app/mycalorimeter/Diary.kt").read_text(encoding="utf-8")
migration = (app / "src/main/java/app/mycalorimeter/Migration.kt").read_text(encoding="utf-8")
auto = app / "build/generated/ksp/debug/kotlin/app/mycalorimeter/AppDatabase_AutoMigration_2_3_Impl.kt"
goals_migration = auto.with_name("AppDatabase_AutoMigration_3_4_Impl.kt")
settings_migration = auto.with_name("AppDatabase_AutoMigration_4_5_Impl.kt")
products_migration = auto.with_name("AppDatabase_AutoMigration_5_6_Impl.kt")
goals_source = (app / "src/main/java/app/mycalorimeter/Goals.kt").read_text(encoding="utf-8")
active = re.search(r'@Query\("([^"]+)"\)\s+abstract fun active', goals_source).group(1)
weight = re.search(r'@Query\("([^"]+)"\)\s+abstract fun weight', goals_source).group(1)
copy_source = (app / "src/main/java/app/mycalorimeter/Copying.kt").read_text(encoding="utf-8")
template_query = re.search(r'@Query\("""(.*?)"""\)', copy_source, re.S).group(1)
lines, recent = re.findall(r'@Query\("""(.*?)"""\)', source, re.S)
with TemporaryDirectory() as root:
    file = Path(root) / "diary.sqlite"
    with closing(sqlite3.connect(file)) as db:
        db.execute("PRAGMA foreign_keys=ON")
        for table in database["entities"]:
            for definition in [table] + table.get("indices", []):
                db.execute(definition["createSql"].replace("${TABLE_NAME}", table["tableName"]))
        db.execute("INSERT INTO product VALUES ('p','v')")
        db.execute("INSERT INTO product_version VALUES ('v','p','Food','100g','220','11','8','26','500',11,1)")
        for i, qty in enumerate(("4", "5"), 1):
            db.execute("INSERT INTO portion VALUES (?, 'v','Food',?,'piece',NULL)", (str(i), qty))
            db.execute("INSERT INTO diary_entry VALUES (?,?,'breakfast',?,?)",
                       (str(i), f"2026-12-0{i}", str(i), i))
        db.commit()
        with db:
            for statement in re.findall(r'db.execSQL\("([^"]+)"\)', migration):
                db.execute(statement)
        expected = json.loads((app / "schemas/app.mycalorimeter.AppDatabase/2.json").read_text())["database"]
        with closing(sqlite3.connect(":memory:")) as clean:
            for table in expected["entities"]:
                name = table["tableName"]
                for definition in [table] + table.get("indices", []):
                    clean.execute(definition["createSql"].replace("${TABLE_NAME}", name))
                for check in ("table_info", "foreign_key_list", "index_list"):
                    query = f"PRAGMA {check}({name})"
                    def metadata(connection):
                        # SQLite assigns ordinal IDs by declaration order.
                        offset = 0 if check == "table_info" else 1
                        return sorted(row[offset:] for row in connection.execute(query))
                    assert metadata(db) == metadata(clean), query
                for index in table.get("indices", []):
                    query = "PRAGMA index_info(" + index["name"] + ")"
                    assert db.execute(query).fetchall() == clean.execute(query).fetchall(), query
        db.execute("INSERT INTO Recipe VALUES ('r','Soup','b2',0)")
        for i, grams in enumerate(("800", "600"), 1):
            batch = f"b{i}"
            db.execute("INSERT INTO recipe_version VALUES (?,'r',?,0,'',?,'4')", (batch,i,grams))
            db.execute("INSERT INTO Ingredient VALUES (?,0,'v','500','g')", (batch,))
        db.execute("INSERT INTO portion VALUES ('dish',NULL,'Soup','150','g',NULL,'b1')")
        db.execute("INSERT INTO diary_entry VALUES ('dish','2026-12-03','lunch','dish',3)")
        db.execute("UPDATE Recipe SET archived=1")
        db.commit()
        # Use the actual migration emitted by Room after assembleDebug.
        with db:
            for statement in re.findall(r'connection.execSQL\("([^"]+)"\)', auto.read_text(encoding="utf-8")):
                db.execute(statement)
        expected = json.loads((app / "schemas/app.mycalorimeter.AppDatabase/3.json").read_text())["database"]
        for table in expected["entities"]:
            columns = db.execute("PRAGMA table_info(" + table["tableName"] + ")").fetchall()
            assert [col[1] for col in columns] == [field["columnName"] for field in table["fields"]]
        with db:
            db.execute("INSERT INTO meal_template VALUES ('menu','Lunch')")
            db.execute("INSERT INTO template_line VALUES ('tl','menu','lunch','dish',0)")
            db.execute("INSERT INTO diary_operation VALUES ('op','2026-12-03',1,1,0)")
            db.execute("INSERT INTO operation_line SELECT 'op',0,* FROM diary_entry WHERE id='dish'")
        try:
            with db:
                db.execute("DELETE FROM diary_entry WHERE id='dish'")
                db.execute("INSERT INTO diary_operation VALUES ('op','2026-12-03',2,1,0)")
        except sqlite3.IntegrityError:
            pass
        else:
            raise AssertionError("Duplicate operation was accepted")
        with db:
            db.execute("INSERT INTO measurement VALUES ('m1','2026-12-01','weight','80.5')")
            db.execute("INSERT INTO measurement VALUES ('m2','2026-12-08','weight','80')")
            db.execute("INSERT INTO measurement VALUES ('m3','2027-01-01','weight','79')")
            for statement in re.findall(r'connection.execSQL\("([^"]+)"\)', goals_migration.read_text(encoding="utf-8")):
                db.execute(statement)
            db.executemany("INSERT INTO goal VALUES (?,?,?,?)", [
                ('a','2026-12-01',2000,'MANUAL'), ('b','2026-12-10',2520,'MAINTENANCE'),
                ('c','2026-12-20',None,'OFF')])
            db.execute("INSERT INTO calculator_profile VALUES (30,'170','MALE','INACTIVE',1)")
        with db:
            for statement in re.findall(r'connection.execSQL\("([^"]+)"\)', settings_migration.read_text(encoding="utf-8")):
                db.execute(statement)
            db.execute("INSERT INTO diary_settings VALUES ('Asia/Krasnoyarsk',2,1)")
        with db:
            for statement in re.findall(r'connection.execSQL\("([^"]+)"\)', products_migration.read_text(encoding="utf-8")):
                db.execute(statement)
        assert db.execute("SELECT archived FROM product").fetchone() == (0,)
        assert db.execute("SELECT revision, servingG, servingMl FROM product_version").fetchone() == (1,None,None)
        expected = json.loads((app / "schemas/app.mycalorimeter.AppDatabase/6.json").read_text())["database"]
        for table in expected["entities"]:
            columns = db.execute("PRAGMA table_info(" + table["tableName"] + ")").fetchall()
            assert {col[1] for col in columns} == {field["columnName"] for field in table["fields"]}
    with closing(sqlite3.connect(file)) as db:
        db.row_factory = sqlite3.Row
        db.create_collation("LOCALIZED", lambda a,b: (a > b) - (a < b))
        assert db.execute("SELECT theme FROM diary_settings WHERE id=1").fetchone()[0] == 2
        assert db.execute(active, dict(day="2026-11-30")).fetchone() is None
        assert db.execute(active, dict(day="2026-12-09")).fetchone()["kcal"] == 2000
        assert db.execute(active, dict(day="2026-12-10")).fetchone()["kcal"] == 2520
        assert db.execute(active, dict(day="2026-12-30")).fetchone()["kcal"] is None
        assert db.execute(weight, dict(today="2026-12-30")).fetchone()["reading"] == "80"
        rows = db.execute(recent).fetchall()
        assert len(rows) == 1 and rows[0]["lastAmount"] == "5"
        old = db.execute(lines, dict(start="2026-12-01", end="2026-12-01")).fetchall()
        dish = db.execute(lines, dict(start="2026-12-03", end="2026-12-03")).fetchone()
        saved = db.execute(template_query, dict(id="menu")).fetchone()
        assert saved["p_batchId"] == "b1" and saved["meal"] == "lunch" and saved["localDay"] == ""
        assert dish["p_batchId"] == "b1" and dish["p_versionId"] is None
        assert len(old) == 1 and old[0]["p_amount"] == "4" and old[0]["v_count"] == 11
        assert not db.execute("PRAGMA foreign_key_check").fetchall()
        print("Room SQL: migrations 1-2-3-4-5-6, products, settings, goals, weight, template, rollback, reopen, foreign keys OK")
