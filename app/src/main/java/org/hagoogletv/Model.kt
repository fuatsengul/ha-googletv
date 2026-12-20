package org.hagoogletv

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject

fun serverAddress(raw: String): String {
    val url = raw.trim().toHttpUrlOrNull() ?: error("address")
    require(url.username.isEmpty() && url.password.isEmpty() &&
        url.encodedPath == "/" && url.query == null && url.fragment == null)
    return url.toString().removeSuffix("/")
}

val supported = setOf("light", "switch", "input_boolean", "camera", "scene", "script",
    "sensor", "binary_sensor", "climate", "weather", "cover", "lock", "humidifier", "water_heater")

data class Thing(
    val id: String, val name: String, val state: String, val kind: String = "",
    val unit: String = "", val brightness: Int? = null, val dimmable: Boolean = false,
    val temp: String = "", val updated: String = "", val room: String = "",
) {
    val domain get() = id.substringBefore('.')
    val available get() = state != "unavailable" && state.isNotEmpty() && (state != "unknown" || scene)
    val on get() = state == "on"
    val sensor get() = domain == "sensor" || domain == "binary_sensor"
    val switch get() = domain == "switch" || domain == "input_boolean"
    val scene get() = domain == "scene" || domain == "script"
    val value get() = when {
        !available -> "Unavailable"
        scene -> if (on) "Running" else "Run"
        domain == "camera" -> "View camera"
        domain == "light" && on && brightness != null -> "On · $brightness%"
        domain == "weather" -> listOf(temp, state.weatherLabel()).filter(String::isNotEmpty).joinToString("  ")
        domain == "binary_sensor" && kind in listOf("door","window","opening","garage_door") -> if (on) "Open" else "Closed"
        domain == "binary_sensor" && kind in listOf("motion","occupancy","presence") -> if (on) "Detected" else "Clear"
        unit.isNotEmpty() -> state + if (unit.startsWith("°") || unit == "%") unit else " $unit"
        else -> state.label()
    }
}

fun String.weatherLabel() = when (this) {
    "partlycloudy" -> "Partly cloudy"
    "clear-night" -> "Clear night"
    "lightning-rainy" -> "Thunderstorms"
    "snowy-rainy" -> "Sleet"
    else -> label()
}
fun String.label() = replace('_', ' ').replaceFirstChar { it.uppercase() }
fun JSONObject.string(k: String) = if (isNull(k)) "" else optString(k)
fun JSONArray.objects() = (0 until length()).mapNotNull { optJSONObject(it) }

fun parseThing(o: JSONObject): Thing? {
    val id = o.string("entity_id")
    if (id.substringBefore('.') !in supported || !entityPattern.matches(id)) return null
    val a = o.optJSONObject("attributes") ?: JSONObject()
    val light = id.startsWith("light.")
    val modes = a.optJSONArray("supported_color_modes")
    val dim = light && (a.optInt("brightness",-1) in 0..255 || modes != null && (0 until modes.length()).any {
        modes.optString(it) !in listOf("onoff", "unknown")
    })
    val t = a.string("temperature")
    return Thing(id, a.string("friendly_name").ifBlank { id.substringAfter('.').label() },
        o.string("state"), a.string("device_class"), a.string("unit_of_measurement"),
        a.optInt("brightness", -1).takeIf { light && it in 0..255 }?.let { (it * 100 + 127) / 255 }, dim,
        if (t.isBlank()) "" else t + a.string("temperature_unit"), o.string("last_updated"))
}

private val entityPattern = Regex("[a-z_]+[.][a-z0-9_]+")
// A sorted map rejects a null key. No selection means the group picker is open.
fun groupContents(groups: Map<String,List<Thing>>, selected: String?): List<Thing> =
    selected?.let { groups[it] }.orEmpty()

class Registry {
    val areas = mutableMapOf<String,String>()
    val devices = mutableMapOf<String,String>()
    val entities = mutableMapOf<String,Pair<String,String>>()
    val hidden = mutableSetOf<String>()

    fun read(type: String, rows: JSONArray) {
        when (type) {
            "area" -> { areas.clear(); rows.objects().forEach { areas[it.string("area_id")] = it.string("name") } }
            "device" -> { devices.clear(); rows.objects().forEach { devices[it.string("id")] = it.string("area_id") } }
            "entity" -> {
                entities.clear()
                hidden.clear()
                for (r in rows.objects()) {
                    val id = r.string("entity_id")
                    if (!r.isNull("hidden_by") || !r.isNull("disabled_by")) hidden.add(id)
                    entities[id] = r.string("area_id") to r.string("device_id")
                }
            }
        }
    }

    fun locate(t: Thing): Thing? {
        if (t.id in hidden) return null
        val (area, device) = entities[t.id] ?: return t
        val room = areas[area.ifEmpty { devices[device] ?: "" }].orEmpty()
        return if (room == t.room) t else t.copy(room = room)
    }
}

// Use explicit, idempotent on/off calls. Never queue actions while offline.
fun command(t: Thing, percent: Int? = null): JSONObject {
    require(t.available && (t.domain == "light" || t.switch || t.scene))
    val data = JSONObject()
    if (percent != null) {
        require(t.dimmable && t.domain == "light" && percent in 1..100)
        data.put("brightness_pct", percent)
    }
    return JSONObject().put("type","call_service").put("domain",t.domain)
        .put("service", if (percent != null || t.scene || !t.on) "turn_on" else "turn_off")
        .put("target", JSONObject().put("entity_id", t.id)).put("service_data",data)
}

fun demo() = listOf(
    Thing("light.pendant", "Pendant", "on", brightness = 75, dimmable = true, room = "Kitchen"),
    Thing("sensor.temp","Temperature","21.4","temperature","°C",room = "Living room"),
    Thing("light.lamp", "Reading lamp", "off", dimmable = true, room = "Living room"),
    Thing("camera.sample","Test pattern","idle",room = "Nursery"),
    Thing("sensor.humidity","Humidity","46","humidity","%",room = "Nursery"),
    Thing("binary_sensor.door","Front door","off","door",room = "Hall"),
    Thing("switch.fan","Fan","off",room = "Bedroom"),
    Thing("scene.evening","Movie night","ready",room = "Living room"),
    Thing("weather.forecast","Forecast","partlycloudy",temp = "16°C"),
    Thing("light.hall","Wall lights","on",room = "Hall"),
    Thing("sensor.co2","Carbon dioxide","574","carbon_dioxide","ppm",room = "Bedroom")
)
