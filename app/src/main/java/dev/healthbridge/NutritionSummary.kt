package dev.healthbridge

import androidx.health.connect.client.records.NutritionRecord
import java.time.*
import java.util.Locale
import kotlinx.serialization.json.*

internal const val intakeRule = "Use Health Connect nutrition.totals once for intake. Meals, dates and macro trends are breakdowns of the same records. Never add Samsung food, meal receipts, estimates or calories burned. If unavailable, report the gap."
internal const val summaryInstructions = "For daily health summaries use get_daily_summary. For weekly health summaries use get_weekly_summary. $intakeRule"
private val macroKeys=listOf("calories","protein_g","carbs_g","fat_g")

private val trackedKeys=macroKeys+listOf("fiber_g","sodium_mg","caffeine_mg")

// Use explicit units and retain only nutrients the source actually supplied.
internal fun NutritionRecord.nutrients():Map<String,Double> = buildMap {
    energy?.let{put("calories",it.inKilocalories)}
    protein?.let{put("protein_g",it.inGrams)}
    totalCarbohydrate?.let{put("carbs_g",it.inGrams)}
    totalFat?.let{put("fat_g",it.inGrams)}
    energyFromFat?.let{put("energy_from_fat_kcal",it.inKilocalories)}
    dietaryFiber?.let{put("fiber_g",it.inGrams)}
    sugar?.let{put("sugar_g",it.inGrams)}
    saturatedFat?.let{put("saturated_fat_g",it.inGrams)}
    unsaturatedFat?.let{put("unsaturated_fat_g",it.inGrams)}
    transFat?.let{put("trans_fat_g",it.inGrams)}
    monounsaturatedFat?.let{put("monounsaturated_fat_g",it.inGrams)}
    polyunsaturatedFat?.let{put("polyunsaturated_fat_g",it.inGrams)}
    sodium?.let{put("sodium_mg",it.inMilligrams)}
    caffeine?.let{put("caffeine_mg",it.inMilligrams)}
    cholesterol?.let{put("cholesterol_mg",it.inMilligrams)}
    potassium?.let{put("potassium_mg",it.inMilligrams)}
    iron?.let{put("iron_mg",it.inMilligrams)}
    calcium?.let{put("calcium_mg",it.inMilligrams)}
    magnesium?.let{put("magnesium_mg",it.inMilligrams)}
    phosphorus?.let{put("phosphorus_mg",it.inMilligrams)}
    zinc?.let{put("zinc_mg",it.inMilligrams)}
    biotin?.let{put("biotin_mg",it.inMilligrams)}
    chloride?.let{put("chloride_mg",it.inMilligrams)}
    chromium?.let{put("chromium_mg",it.inMilligrams)}
    copper?.let{put("copper_mg",it.inMilligrams)}
    folate?.let{put("folate_mg",it.inMilligrams)}
    folicAcid?.let{put("folic_acid_mg",it.inMilligrams)}
    iodine?.let{put("iodine_mg",it.inMilligrams)}
    manganese?.let{put("manganese_mg",it.inMilligrams)}
    molybdenum?.let{put("molybdenum_mg",it.inMilligrams)}
    niacin?.let{put("niacin_mg",it.inMilligrams)}
    pantothenicAcid?.let{put("pantothenic_acid_mg",it.inMilligrams)}
    riboflavin?.let{put("riboflavin_mg",it.inMilligrams)}
    selenium?.let{put("selenium_mg",it.inMilligrams)}
    thiamin?.let{put("thiamin_mg",it.inMilligrams)}
    vitaminA?.let{put("vitamin_a_mg",it.inMilligrams)}
    vitaminB6?.let{put("vitamin_b6_mg",it.inMilligrams)}
    vitaminB12?.let{put("vitamin_b12_mg",it.inMilligrams)}
    vitaminC?.let{put("vitamin_c_mg",it.inMilligrams)}
    vitaminD?.let{put("vitamin_d_mg",it.inMilligrams)}
    vitaminE?.let{put("vitamin_e_mg",it.inMilligrams)}
    vitaminK?.let{put("vitamin_k_mg",it.inMilligrams)}
}

internal data class FoodEntry(
    val record:NutritionRecord,
    val values:Map<String,Double> = record.nutrients(),
    val origins:Set<String> = setOf(record.metadata.dataOrigin.packageName)
)
internal data class FoodBatch(val entries:List<FoodEntry>,val duplicates:Int)
private data class MirrorKey(val time:Instant,val type:Int,val name:String,val kcal:Double)
private val whitespace=Regex("\\s+")

internal fun uniqueFood(rows:List<NutritionRecord>,owner:String,mealType:Int?=null):FoodBatch {
    // Resolve identities before grouping by food or adding nutrients. Blank IDs are not identities.
    val ids=mutableSetOf<String>()
    val clients=mutableSetOf<Pair<String,String>>()
    val latest=rows.sortedWith(compareByDescending<NutritionRecord>{it.metadata.clientRecordVersion}
        .thenByDescending{it.metadata.lastModifiedTime}.thenBy{it.metadata.id}).filter { row->
        val m=row.metadata
        val client=m.clientRecordId?.takeIf{it.isNotBlank()}?.let{m.dataOrigin.packageName to it}
        val repeated=(m.id.isNotBlank() && !ids.add(m.id)) or (client!=null && !clients.add(client))
        !repeated && (mealType==null || row.mealType==mealType)
    }.sortedWith(compareBy<NutritionRecord>({it.startTime},{it.metadata.dataOrigin.packageName!=owner},
        {it.metadata.dataOrigin.packageName},{it.metadata.id}))
    val food=mutableListOf<FoodEntry>()
    val groups=latest.map(::FoodEntry).groupBy { item->
        val r=item.record
        val name=r.name.orEmpty().trim().lowercase(Locale.ROOT).replace(whitespace," ")
        val kcal=item.values["calories"]
        if(r.metadata.dataOrigin.packageName.isBlank() || name.isBlank() || kcal==null || (kcal<=0 && item.values["caffeine_mg"]==null))null
        else MirrorKey(r.startTime,r.mealType,name,kcal)
    }
    for((key,items) in groups) {
        if(key==null || items.size==1)food+=items
        else food+=matchMirrors(items)
    }
    food.sortBy { it.record.startTime }
    val seen=if(mealType==null)rows.size else rows.count{it.mealType==mealType}
    return FoodBatch(food,seen-food.size)
}

private fun ambiguous():Nothing=throw BridgeFailure("AMBIGUOUS_MEALS","Could not safely match repeated servings. Review the source entries in Health Connect.")

// For each source, find a maximum one-to-one matching before merging any values.
// A flexible entry can move to another slot to leave a specific match available.
private fun matchMirrors(items:List<FoodEntry>):List<FoodEntry> {
    val slots=mutableListOf<FoodEntry>()
    for(batch in items.groupBy{it.record.metadata.dataOrigin.packageName}.values) {
        if(slots.isEmpty()){slots+=batch;continue}
        val assigned=IntArray(slots.size){-1}
        val destination=IntArray(batch.size){-1}
        for(start in batch.indices) {
            val via=IntArray(slots.size){-1}
            val queue=ArrayDeque<Int>()
            queue.addLast(start)
            search@ while(queue.isNotEmpty()) {
                val i=queue.removeFirst()
                for(j in slots.indices) {
                    if(via[j]!=-1)continue
                    val existing=slots[j].values
                    if(batch[i].values.any{(k,v)->existing[k]?.let{it!=v}?:false})continue
                    via[j]=i
                    if(assigned[j]!=-1){queue.addLast(assigned[j]);continue}
                    var free=j
                    while(free!=-1) {
                        val candidate=via[free]
                        val previous=destination[candidate]
                        assigned[free]=candidate
                        destination[candidate]=free
                        free=previous
                    }
                    break@search
                }
            }
        }
        for((i,item) in batch.withIndex()) {
            val target=destination[i]
            if(target==-1)slots+=item
            else {
                val prior=slots[target]
                slots[target]=prior.copy(values=prior.values+item.values,origins=prior.origins+item.origins)
            }
        }
    }
    val counts=items.groupingBy{it.record.metadata.dataOrigin.packageName}.eachCount()
    val minimum=counts.values.max()
    if(counts.size<=2 || slots.size==minimum)return slots
    if(items.size>80)ambiguous()
    // Entries that cannot match any other app are independent servings. Remove
    // them before searching so they do not create an impossible lower bound.
    val (linked,isolated)=items.partition { item->
        items.any { other->
            item.origins!=other.origins &&
                item.values.all{(k,v)->other.values[k]?.let{it==v}?:true}
        }
    }
    if(isolated.isNotEmpty()) {
        if(linked.isEmpty())return isolated
        return matchMirrors(linked)+isolated
    }
    return resolveAmbiguity(items,slots,minimum)
}

// With three or more sources, an earlier flexible assignment may need to move.
// Search only groups where fewer servings are possible. Fail closed if pathological
// input would make the search too costly, instead of returning an inflated total.
private fun resolveAmbiguity(items:List<FoodEntry>,initial:List<FoodEntry>,minimum:Int):List<FoodEntry> {
    var remaining=50000
    var best=initial
    val groups=mutableListOf<FoodEntry>()
    fun assign(i:Int) {
        if(best.size==minimum || groups.size>=best.size)return
        if(--remaining<0)ambiguous()
        if(i==items.size){best=groups.toList();return}
        val item=items[i]
        val origin=item.record.metadata.dataOrigin.packageName
        val tried=mutableSetOf<Pair<Set<String>,Map<String,Double>>>()
        for(j in groups.indices) {
            val group=groups[j]
            if(origin in group.origins || !tried.add(group.origins to group.values))continue
            if(item.values.any{(k,v)->group.values[k]?.let{it!=v}?:false})continue
            groups[j]=group.copy(values=group.values+item.values,origins=group.origins+origin)
            assign(i+1)
            groups[j]=group
            if(best.size==minimum)return
        }
        groups.add(item)
        assign(i+1)
        groups.removeAt(groups.lastIndex)
    }
    assign(0)
    return best
}

internal fun sums(items:List<FoodEntry>,includeExtras:Boolean=true):JsonObject=buildJsonObject{
    val keys=(if(includeExtras)trackedKeys else macroKeys).toMutableSet()
    if(includeExtras)items.forEach { keys.addAll(it.values.keys) }
    for(k in keys)put(k,items.mapNotNull{it.values[k]}.takeIf{it.isNotEmpty()}?.sum())
}
private fun coverage(items:List<FoodEntry>,keys:Set<String>)=buildJsonObject {
    for(key in keys) {
        val n=items.count{key in it.values}
        if(n<items.size)put(key,n)
    }
}
internal fun FoodBatch.summary(first:LocalDate,last:LocalDate,zone:ZoneId,owner:String,
                               mealType:String?=null,trends:Boolean=false,weekly:Boolean=false)=buildJsonObject {
    val byDay=entries.groupBy{it.record.startTime.atZone(zone).toLocalDate()}
    put("source","Health Connect");put("timeZone",zone.id)
    put("startDate",first.toString());put("endDate",last.toString())
    if(first==last)put("date",first.toString())
    mealType?.let{put("mealType",it)}
    put("entryCount",entries.size);put("daysLogged",byDay.size);put("duplicatesExcluded",duplicates)
    val period=sums(entries)
    put("totals",period);put("incomplete",coverage(entries,period.keys))
    put("note","Totals include recorded amounts once. Incomplete lists known entry counts per nutrient. Unlogged days and missing nutrients are unknown. Never add meals or daily rows to totals.")
    if(trends || weekly || first!=last)putJsonArray("rows") {
        var date=first
        while(date<=last) {
            val items=byDay[date].orEmpty()
            addJsonObject {
                put("date",date.toString());put("meals",items.size)
                if(items.isNotEmpty()){
                    val totals=sums(items).filterKeys { it in trackedKeys }
                    totals.forEach{(k,v)->put(k,v)}
                    put("incomplete",coverage(items,totals.keys))
                }
            }
            date=date.plusDays(1)
        }
    }
    if(!trends)putJsonArray("meals") {
        for(item in entries)addJsonObject {
            val row=item.record
            put("recordId",row.metadata.id);put("loggedByHealthBridge",row.metadata.dataOrigin.packageName==owner)
            put("time",row.startTime.atZone(zone).toOffsetDateTime().toString())
            put("meal_type",mealCodes.entries.find{it.value==row.mealType}?.key?:"unknown")
            put("food_name",row.name)
            caffeineFields(item.caffeineInfo(),row.mealFlag()?.endsWith("a") == true)
            macroKeys.forEach{put(it,item.values[it])}
            item.values.filterKeys{it !in macroKeys && it != "caffeine_mg"}.forEach{(k,v)->put(k,v)}
        }
    }
}
