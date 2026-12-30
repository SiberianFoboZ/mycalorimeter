package app.mycalorimeter

import androidx.room.*
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

enum class GoalSource { MANUAL, MAINTENANCE, OFF }

@Entity(tableName = "goal",indices = [Index("effectiveDay",unique = true)])
data class Goal(@PrimaryKey val id: String, val effectiveDay: String, val kcal: Int?, val source: GoalSource)

@Entity(tableName = "calculator_profile")
data class CalculatorProfile(val age: Int, val height: String, val sex: Sex, val activity: ActivityLevel,
                             @PrimaryKey val id: Int = 1)

@Dao
abstract class GoalDao {
    @Query("SELECT * FROM goal ORDER BY effectiveDay DESC")
    abstract fun history(): Flow<List<Goal>>

    @Query("SELECT * FROM goal WHERE effectiveDay <= :day ORDER BY effectiveDay DESC LIMIT 1")
    abstract fun active(day: String): Flow<Goal?>

    @Query("SELECT * FROM measurement WHERE kind='weight' AND localDay <= :today ORDER BY localDay DESC LIMIT 1")
    abstract fun weight(today: String): Flow<Measurement?>

    @Query("SELECT * FROM calculator_profile WHERE id=1")
    abstract fun profile(): Flow<CalculatorProfile?>

    @Query("SELECT id FROM goal WHERE effectiveDay=:day")
    protected abstract suspend fun previousId(day: String): String?

    @Upsert protected abstract suspend fun save(goal: Goal)
    @Upsert protected abstract suspend fun save(profile: CalculatorProfile)

    @Transaction
    open suspend fun confirm(day: String, kcal: Int?, source: GoalSource, profile: CalculatorProfile?) {
        LocalDate.parse(day)
        require(if (source == GoalSource.OFF) kcal == null else kcal != null && kcal > 0)
        require((source == GoalSource.MAINTENANCE) == (profile != null))
        if (profile != null) save(profile)
        save(Goal(previousId(day) ?: uuid(), day, kcal, source))
    }
}
