package app.mycalorimeter

import androidx.room.*

@Entity(tableName = "diary_settings")
data class DiarySettings(val zone: String, val theme: Int, @PrimaryKey val id: Int = 1)

@Dao
interface SettingsDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun initialize(settings: DiarySettings)

    @Query("SELECT * FROM diary_settings WHERE id=1")
    suspend fun current(): DiarySettings

    @Query("UPDATE diary_settings SET theme=:theme WHERE id=1")
    suspend fun theme(theme: Int)
}
