package dev.healthbridge

import android.app.Application
import android.net.*
import java.net.Inet4Address
import java.security.SecureRandom
import java.time.LocalTime
import java.util.Base64
import androidx.core.content.edit
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.json.*

internal data class RequestEntry(val time: LocalTime, val name: String, val result: String)

internal class RequestLog {
    val entries = MutableStateFlow<List<RequestEntry>>(emptyList())

    fun record(name: String, result: String) {
        val entry = RequestEntry(LocalTime.now(), name, result)
        entries.update { listOf(entry) + it.take(9) }
    }
}

internal fun newToken(): String = Base64.getUrlEncoder().withoutPadding()
    .encodeToString(ByteArray(32).also { SecureRandom().nextBytes(it) })

internal enum class Phase { Off, Starting, Online, Stopping }
internal data class ServerState(val phase: Phase = Phase.Off, val error: String? = null)

class BridgeApp : Application() {
    internal val samsung by lazy { SamsungHealthManager(this) }
    internal val connect by lazy { HealthConnectNutritionManager(this) }
    internal val workPower by lazy { WorkPower(this) }
    internal val bedtime by lazy { BedtimeCoordinator(this) }
    internal val wellnessStore by lazy { WellnessStore(this) }
    internal val requests = RequestLog()
    internal val remote by lazy { RemoteAccess(this) }
    internal val state = MutableStateFlow(ServerState())
    internal val wifi = MutableStateFlow<String?>(null)
    internal val serverLock = Mutex()
    internal val token = MutableStateFlow("")
    private val settings by lazy { getSharedPreferences("access", MODE_PRIVATE) }

    override fun onCreate() {
        super.onCreate()
        ForecastAlarms.honorSystemStop(this)
        val saved = settings.getString("token", null)
        if (saved.isNullOrBlank()) regenerate() else token.value = saved
        val networkRequest = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
        val networks = linkedMapOf<Network, String>()
        getSystemService(ConnectivityManager::class.java).registerNetworkCallback(
            networkRequest, object : ConnectivityManager.NetworkCallback() {
                override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) {
                    val ip = properties.linkAddresses.map { it.address }
                        .firstOrNull { it is Inet4Address && !it.isLoopbackAddress && !it.isLinkLocalAddress }
                        ?.hostAddress
                    if (ip == null) networks.remove(network) else networks[network] = ip
                    wifi.value = networks.values.firstOrNull()
                }

                override fun onLost(network: Network) {
                    networks.remove(network)
                    wifi.value = networks.values.firstOrNull()
                }
            }
        )
    }

    internal fun regenerate() {
        val fresh = newToken()
        settings.edit { putString("token", fresh) }
        token.value = fresh
    }

    internal suspend fun execute(command: Command) = executeFrom(null, command)

    internal suspend fun executeFrom(agent: Agent?, command: Command): JsonObject {
        fun authorize() {
            if (!personalAllowed(command,agent)) throw BridgeFailure("PRIVATE",
                "Enable the relevant sharing switch for this remote agent in Manage agents on the phone.")
            if (agent == null) return
            val active = remote.agents.value.firstOrNull { it.id == agent.id }
            val needsWrite = command is Command.Log || command is Command.Delete ||
                (command is Command.Wellness && !isReadTool(command.tool))
            if (!remote.enabled.value || !agent.stillPermitted(active, needsWrite) || !personalAllowed(command,active) ||
                (command is Command.Window && !personalAllowed(command,null) && agent.revision!=active?.revision)) {
                throw BridgeFailure("REVOKED", "Agent permission is no longer active.")
            }
        }
        authorize()
        if (command is Command.Delete) {
            if (!remote.deletion.confirm(agent?.name, command.id, authorize=::authorize)) {
                throw BridgeFailure("NOT_APPROVED", "Deletion requires approval on the phone within 32 seconds.")
            }
            authorize()
        }
        if(command is Command.Wellness && !isReadTool(command.tool)) {
            if(!remote.deletion.confirm(agent?.name,command.tool,command.details(),::authorize)) {
                throw BridgeFailure("NOT_APPROVED","Open HealthBridge and approve this wellness entry within 32 seconds.")
            }
            authorize()
        }
        val result = workPower.during(ActiveWork.Request) { perform(command, ::authorize) }
        if (command is Command.Window || command is Command.Wellness) authorize()
        return result
    }

    private suspend fun expanded(q:Command.Window) = withContext(Dispatchers.IO) {
        val data=when(q.tool) {
            "get_metric_availability" -> buildJsonObject {
                put("healthConnect",connect.status())
                val permissions=samsung.availability()
                if ("error" in permissions) put("samsung",permissions)
                else permissions.forEach { (k,v) -> put(k,v) }
            }
            "get_weekly_summary" -> return@withContext healthSummary(q)
            "get_meal","get_meal_diary" -> connect.intake(q)
            "get_macro_trends" -> connect.trends(q)
            else -> samsung.extended(q)
        }
        val source=when(q.tool) {
            "get_meal","get_meal_diary","get_macro_trends" -> "Health Connect"
            "get_metric_availability" -> "HealthBridge"
            else -> "Samsung Health"
        }
        JsonObject(q.frame()+data+("source" to JsonPrimitive(source)))
    }

    private fun mealDose(meal: Command.Log): MealCaffeine? {
        val profiles = if (meal.drink.mg != null) emptyList() else
            wellnessStore.get("logs")?.let(::beverageProfiles).orEmpty()
        return resolveCaffeine(meal, profiles)
    }

    private suspend fun perform(command: Command, authorize: () -> Unit): JsonObject = when (command) {
        is Command.Summary -> withContext(Dispatchers.IO) {
            healthSummary(Command.Window("get_daily_summary",command.date,command.date,zone=command.zone))
        }
        is Command.Query -> samsung.query(command)
        is Command.Window -> expanded(command)
        is Command.Wellness -> withContext(Dispatchers.IO) { wellness(command,authorize) }
        is Command.Preview -> withContext(Dispatchers.IO) {
            JsonObject(mealFields(command.meal, mealDose(command.meal)) + ("saved" to JsonPrimitive(false)))
        }
        is Command.Log -> withContext(Dispatchers.IO) {
            val dose = mealDose(command)
            val at = command.drink.at ?: mealTime(command.date, java.time.ZonedDateTime.now())
            val receipt = connect.logNutrition(command.type, command.name, command.calories, command.protein,
                command.carbs, command.fat, command.date, authorize, command.fiberGrams, command.sodiumMg,
                dose, at, mealIdentity(command, at), command.drink.at == null)
            val savedTime = java.time.Instant.parse(receipt.str("time")).atZone(at.zone)
            JsonObject(receipt + ("meal" to mealFields(command, dose, savedTime)) +
                ("source" to JsonPrimitive("Health Connect")))
        }
        is Command.Delete -> connect.deleteNutritionRecord(command.id, authorize)
    }
}

internal fun mealFields(meal:Command.Log, dose:MealCaffeine? = resolveCaffeine(meal),
                        at:java.time.ZonedDateTime = meal.drink.at ?: mealTime(meal.date, java.time.ZonedDateTime.now())) = buildJsonObject {
    put("meal_type",meal.type);put("food_name",meal.name);put("calories",meal.calories)
    put("protein_g",meal.protein);put("carbs_g",meal.carbs);put("fat_g",meal.fat)
    meal.fiberGrams?.let { put("fiber_g",it) }
    meal.sodiumMg?.let { put("sodium_mg",it) }
    put("date",at.toLocalDate().toString())
    put("time",at.toOffsetDateTime().toString())
    caffeineFields(dose, meal.drink.at == null)
}
