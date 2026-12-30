"""Run with python docs/check_schema.py. Uses only an in-memory database."""
import sqlite3
import unittest
from fractions import Fraction
from pathlib import Path


class SchemaTest(unittest.TestCase):
    def setUp(self):
        self.db = sqlite3.connect(":memory:")
        self.addCleanup(self.db.close)
        self.db.executescript(Path(__file__).with_name("schema.sql").read_text())
        self.sql = self.db.execute
        with self.db:
            self.sql("INSERT INTO product VALUES ('p','v1',0)")
            self.sql("""INSERT INTO product_version
                (id,product_id,version_no,created_ms,name,basis,kcal)
                VALUES ('v1','p',1,1,'Творог','100g','120')""")
            self.sql("INSERT INTO recipe VALUES ('r','Блюдо','r1',0)")
            self.sql("INSERT INTO recipe_version VALUES ('r1','r',1,1,NULL,'800','4')")
            self.sql("INSERT INTO ingredient VALUES ('i','r1',0,'v1','1000','g')")
            self.sql("INSERT INTO portion VALUES ('a','Блюдо',NULL,'r1','150','g',NULL)")
            self.sql("INSERT INTO diary_entry VALUES ('e','2026-12-01','breakfast','a',1)")

    def test_measurements(self):
        with self.db:
            self.sql("INSERT INTO measurement_type(id,code,name,unit) VALUES ('w','weight','Вес','kg')")
            self.sql("INSERT INTO measurement_type(id,name,unit) VALUES ('arm','Бицепс','см')")
            self.db.executemany("INSERT INTO measurement VALUES (?,?,?,?)", [
                ('m1','w','2026-12-02','80.5'), ('m2','arm','2026-12-02','34'),
                ('m3','w','2026-12-09','80')])
            self.sql("UPDATE measurement SET reading='80.7' WHERE id='m1'")
        with self.assertRaises(sqlite3.IntegrityError), self.db:
            self.sql("INSERT INTO measurement VALUES ('dup','w','2026-12-02','81')")
        rows = self.sql("""SELECT reading FROM measurement m JOIN measurement_type t
            ON t.id=m.type_id WHERE t.code='weight' AND local_day<='2026-12-31'
            ORDER BY local_day DESC""").fetchall()
        self.assertEqual(rows, [('80',), ('80.7',)])
        self.assertEqual(self.sql("SELECT reading FROM measurement WHERE id='m2'").fetchone(), ('34',))

    def test_theme(self):
        with self.db:
            self.sql("INSERT INTO profile(id,zone_id) VALUES ('me','Asia/Krasnoyarsk')")
            self.assertEqual(self.sql("SELECT theme FROM profile").fetchone(), ('system',))
            self.sql("UPDATE profile SET theme='dark'")
        with self.assertRaises(sqlite3.IntegrityError), self.db:
            self.sql("UPDATE profile SET theme='invalid'")
        self.assertEqual(self.sql("SELECT theme FROM profile").fetchone(), ('dark',))

    def test_pieces(self):
        insert = """INSERT INTO product_version
            (id,product_id,version_no,created_ms,name,basis,kcal,protein_g,fat_g,carbs_g,
             piece_mass_g,piece_count,piece_estimated)
            VALUES (?, 'pack', ?, 1, 'Дамплинги','100g','220','11','8','26',?,?,?)"""
        with self.db:
            self.sql("INSERT INTO product VALUES ('pack','old',0)")
            self.sql(insert, ('old', 1, '500', 11, 1))
            self.sql("INSERT INTO portion VALUES ('four','Дамплинги','old',NULL,'4','piece',NULL)")
            self.sql("INSERT INTO ingredient VALUES ('d','r1',1,'old','2','piece')")
            self.sql(insert, ('new', 2, '500', 10, 1))
            self.sql("UPDATE product SET current_version_id='new' WHERE id='pack'")
            self.sql("INSERT INTO portion VALUES ('new4','Дамплинги','new',NULL,'4','piece',NULL)")
        rows = self.sql("""SELECT amount,piece_mass_g,piece_count,kcal,protein_g,fat_g,carbs_g
            FROM portion p JOIN product_version v ON p.product_version_id=v.id
            WHERE p.unit='piece' ORDER BY version_no""")
        totals = []
        for amount, mass, count, *values in rows:
            ratio = Fraction(amount) * Fraction(mass) / (count * 100)
            totals.append([ratio * Fraction(value) for value in values])
        self.assertEqual(totals[0], [400, 20, Fraction(160, 11), Fraction(520, 11)])
        self.assertEqual(totals[1][0], 440)
        for mass, count, estimate in [('0', None, 0), ('500', 0, 1), ('500', 1.5, 1),
                                      (None, 11, 1), ('500', 11, 0)]:
            with self.subTest(mass=mass, count=count), self.assertRaises(sqlite3.IntegrityError), self.db:
                self.sql(insert, ('bad', 3, mass, count, estimate))

    def test_piece_and_serving(self):
        with self.db:
            self.sql("""INSERT INTO product_version
                (id,product_id,version_no,created_ms,name,basis,kcal,serving_g,piece_mass_g)
                VALUES ('cookie','p',2,2,'Печенье','serving','300','60','20')""")
            self.sql("INSERT INTO portion VALUES ('two','Печенье','cookie',NULL,'2','piece',NULL)")
        row = self.sql("""SELECT amount,piece_mass_g,kcal,serving_g FROM portion p
            JOIN product_version v ON p.product_version_id=v.id WHERE p.id='two'""").fetchone()
        amount, mass, kcal, serving = map(Fraction, row)
        self.assertEqual(amount * mass * kcal / serving, 200)

    def test_history(self):
        with self.db:
            self.sql("INSERT INTO meal_template VALUES ('t','Утро')")
            self.sql("INSERT INTO template_line VALUES ('l','t','breakfast',0,'a')")
            self.sql("INSERT INTO recipe_version VALUES ('r2','r',2,2,NULL,'600','4')")
            self.sql("INSERT INTO ingredient VALUES ('j','r2',0,'v1','1000','g')")
            self.sql("UPDATE recipe SET current_version_id='r2'")
            self.sql("""INSERT INTO product_version
                (id,product_id,version_no,created_ms,name,basis,kcal)
                VALUES ('v2','p',2,2,'Творог','100g','150')""")
            self.sql("UPDATE product SET current_version_id='v2'")
            self.sql("INSERT INTO portion VALUES ('b','Блюдо',NULL,'r2','150','g',NULL)")
            self.sql("UPDATE diary_entry SET portion_id='b'")
        # Simple fixture with one ingredient per version and whole grams.
        rows = self.sql("""SELECT p.id, v.kcal*i.amount*p.amount/(100*r.yield_g)
            FROM portion p JOIN recipe_version r ON r.id=p.recipe_version_id
            JOIN ingredient i ON i.recipe_version_id=r.id
            JOIN product_version v ON v.id=i.product_version_id ORDER BY p.id""")
        self.assertEqual(rows.fetchall(), [('a', 225), ('b', 300)])
        self.assertEqual(self.sql("SELECT portion_id FROM template_line").fetchone(), ('a',))

    def test_wrong_owner_and_missing_reference(self):
        for statement in [
            "INSERT INTO recipe VALUES ('other','Другое','r1',0)",
            "INSERT INTO portion VALUES ('x','Блюдо',NULL,'missing','1','g',NULL)",
            "INSERT INTO portion VALUES ('x','Блюдо','v1','r1','1','g',NULL)",
            "DELETE FROM product_version WHERE id='v1'",
        ]:
            with self.subTest(statement=statement), self.assertRaises(sqlite3.IntegrityError), self.db:
                self.sql(statement)
        self.assertEqual(self.sql("PRAGMA foreign_key_check").fetchall(), [])

    def test_replace_and_undo(self):
        original = self.sql("SELECT * FROM diary_entry").fetchall()
        start = "INSERT INTO diary_operation VALUES ('op','replace',2,NULL)"
        with self.db:
            self.sql(start)
            self.sql("INSERT INTO operation_line SELECT 'op','before',* FROM diary_entry")
            self.sql("DELETE FROM diary_entry")
            self.sql("INSERT INTO portion VALUES ('c','Кофе',NULL,NULL,NULL,NULL,'50')")
            self.sql("INSERT INTO diary_entry VALUES ('f','2026-12-01','breakfast','c',2)")
            self.sql("INSERT INTO operation_line SELECT 'op','after',* FROM diary_entry")
        with self.assertRaises(sqlite3.IntegrityError), self.db:
            self.sql(start)
        with self.db:
            self.sql("DELETE FROM diary_entry WHERE id='f'")
            self.sql("""INSERT INTO diary_entry SELECT entry_id,local_day,meal,portion_id,recorded_ms
                        FROM operation_line WHERE operation_id='op' AND phase='before'""")
            self.sql("UPDATE diary_operation SET undone_ms=3 WHERE id='op'")
        self.assertEqual(self.sql("SELECT * FROM diary_entry").fetchall(), original)


if __name__ == "__main__":
    unittest.main()
