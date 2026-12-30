package app.mollyhub.food

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** One row of the Notion Food Log: a meal on a day. Notion is the home of these; the phone keeps a copy. */
@Entity(tableName = "food_meal", indices = [Index("epochDay"), Index(value = ["notionId"], unique = true)])
data class FoodMealEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val notionId: String?,
    val epochDay: Long,
    /** 早餐 / 午餐 / 下午茶 / 晚餐 / 宵夜 (null when Notion has none). */
    val slot: String?,
    /** 自煮 / 外賣 / 堂食. */
    val how: String?,
    val title: String,
    /** Notion page ids of Food List rows (食咗), JSON array. */
    val foodsJson: String = "[]",
    /** Notion page ids of Food Contact rows (同邊個), JSON array. */
    val peopleJson: String = "[]",
    val editedAt: Long = 0,
    /** HH:mm when the meal was eaten, if known (Notion date with a time, or food_log_save). */
    val time: String? = null,
)

/** Food List row (name, 類型, 陣營). */
@Entity(tableName = "food_item")
data class FoodItemEntity(
    @PrimaryKey val notionId: String,
    val name: String,
    val type: String?,
    /** 健康 / 垃圾 / null. */
    val camp: String?,
)

/** Food Contact row (聯絡人). */
@Entity(tableName = "food_contact")
data class FoodContactEntity(
    @PrimaryKey val notionId: String,
    val name: String,
)

@Dao
interface FoodDao {
    @Query("SELECT * FROM food_meal WHERE epochDay >= :from AND epochDay < :to ORDER BY epochDay, id")
    fun observeRange(from: Long, to: Long): Flow<List<FoodMealEntity>>

    @Query("SELECT * FROM food_meal WHERE epochDay >= :from AND epochDay < :to ORDER BY epochDay, id")
    suspend fun range(from: Long, to: Long): List<FoodMealEntity>

    @Query("SELECT * FROM food_meal WHERE id = :id")
    suspend fun byId(id: Long): FoodMealEntity?

    @Query("SELECT * FROM food_meal WHERE notionId = :notionId")
    suspend fun byNotion(notionId: String): FoodMealEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMeal(m: FoodMealEntity): Long

    @Query("DELETE FROM food_meal WHERE notionId IN (:ids)")
    suspend fun deleteMeals(ids: List<String>)

    @Query("SELECT notionId FROM food_meal WHERE epochDay >= :from AND notionId IS NOT NULL")
    suspend fun notionIdsSince(from: Long): List<String>

    @Upsert suspend fun upsertItems(items: List<FoodItemEntity>)
    @Upsert suspend fun upsertContacts(items: List<FoodContactEntity>)

    /** Meals saved on the phone that are not in Notion yet. */
    @Query("SELECT * FROM food_meal WHERE notionId IS NULL ORDER BY id")
    suspend fun pendingMeals(): List<FoodMealEntity>

    @Query("SELECT COUNT(*) FROM food_meal WHERE notionId IS NULL")
    suspend fun pendingCount(): Int

    @Query("SELECT * FROM food_meal WHERE foodsJson LIKE '%local:%' OR peopleJson LIKE '%local:%'")
    suspend fun mealsWithLocalRefs(): List<FoodMealEntity>

    @androidx.room.Update suspend fun updateMeal(m: FoodMealEntity)

    @Query("DELETE FROM food_item WHERE notionId = :id") suspend fun deleteItem(id: String)
    @Query("DELETE FROM food_contact WHERE notionId = :id") suspend fun deleteContact(id: String)

    @Query("SELECT * FROM food_item") fun observeItems(): Flow<List<FoodItemEntity>>
    @Query("SELECT * FROM food_item") suspend fun items(): List<FoodItemEntity>
    @Query("SELECT * FROM food_contact") fun observeContacts(): Flow<List<FoodContactEntity>>
    @Query("SELECT * FROM food_contact") suspend fun contacts(): List<FoodContactEntity>
}

object FoodSlots {
    val ORDER = listOf("早餐", "午餐", "下午茶", "晚餐", "宵夜")
    /** 下午茶 and 宵夜 only show when something was eaten. */
    val ALWAYS = listOf("早餐", "午餐", "晚餐")
    fun rank(slot: String?) = ORDER.indexOf(slot).let { if (it < 0) ORDER.size else it }
    /** Slots to show for a day, always in meal order: 早餐 → 午餐 → 下午茶 → 晚餐 → 宵夜. */
    fun visible(eaten: List<String>): List<String> = (ALWAYS + eaten.filter { it in ORDER }).distinct().sortedBy(::rank)
}

/** A meal ready for display: foods and people resolved to names. */
data class MealView(val meal: FoodMealEntity, val foods: List<FoodItemEntity>, val people: List<FoodContactEntity>)

fun ids(json: String): List<String> = runCatching {
    val a = org.json.JSONArray(json); List(a.length()) { a.getString(it) }
}.getOrDefault(emptyList())

/** Healthy share of a set of meals: (健康 count, 垃圾 count). Foods without a 陣營 don't count. */
fun healthCounts(meals: List<MealView>): Pair<Int, Int> {
    val foods = meals.flatMap { it.foods }
    return foods.count { it.camp == "健康" } to foods.count { it.camp == "垃圾" }
}
