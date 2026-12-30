package app.mycalorimeter

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

// Keep portion in place: existing diary entries already reference it.
val migration1To2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `Recipe` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `currentId` TEXT NOT NULL, `archived` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        db.execSQL("CREATE TABLE IF NOT EXISTS `recipe_version` (`id` TEXT NOT NULL, `recipeId` TEXT NOT NULL, `number` INTEGER NOT NULL, `created` INTEGER NOT NULL, `label` TEXT NOT NULL, `grams` TEXT, `servings` TEXT, PRIMARY KEY(`id`), FOREIGN KEY(`recipeId`) REFERENCES `Recipe`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION )")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_recipe_version_recipeId_number` ON `recipe_version` (`recipeId`, `number`)")
        db.execSQL("CREATE TABLE IF NOT EXISTS `Ingredient` (`batchId` TEXT NOT NULL, `position` INTEGER NOT NULL, `productVersionId` TEXT NOT NULL, `amount` TEXT NOT NULL, `unit` TEXT NOT NULL, PRIMARY KEY(`batchId`, `position`), FOREIGN KEY(`batchId`) REFERENCES `recipe_version`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION , FOREIGN KEY(`productVersionId`) REFERENCES `product_version`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION )")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_Ingredient_productVersionId` ON `Ingredient` (`productVersionId`)")
        db.execSQL("ALTER TABLE portion ADD COLUMN batchId TEXT REFERENCES recipe_version(id)")
        db.execSQL("CREATE INDEX index_portion_batchId ON portion(batchId)")
    }
}
