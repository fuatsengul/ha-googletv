package org.hagoogletv

import org.json.JSONObject
import java.time.Instant

// Home Assistant sends compressed timestamps as Unix seconds.
internal fun isoStamp(seconds: Double): String =
    if (seconds.isNaN()) "" else Instant.ofEpochMilli(Math.round(seconds * 1000)).toString()

// Mirrors Home Assistant's subscribe_entities stream. The server sends every state once
// under "a", then only differences under "c" and removed IDs under "r". Raw attributes are
// kept for supported entities only, so differences for other domains cost a map lookup.
internal class EntityStore {
    private val raw = mutableMapOf<String,JSONObject>()
    val things = mutableMapOf<String,Thing>()

    // Calls changed(id, before, after) for each supported entity whose parsed value changed.
    fun apply(event: JSONObject, changed: (String, Thing?, Thing?) -> Unit) {
        event.optJSONObject("a")?.let { added ->
            for (id in added.keys()) {
                val c = added.optJSONObject(id) ?: continue
                val stamp = c.optDouble("lu").takeUnless { it.isNaN() } ?: c.optDouble("lc")
                store(id, JSONObject().put("entity_id",id).put("state",c.string("s"))
                    .put("attributes",c.optJSONObject("a") ?: JSONObject())
                    .put("last_updated",isoStamp(stamp)), changed)
            }
        }
        event.optJSONArray("r")?.let { removed ->
            for (i in 0 until removed.length()) {
                val id = removed.optString(i)
                raw.remove(id)
                things.remove(id)?.let { changed(id,it,null) }
            }
        }
        event.optJSONObject("c")?.let { diffs ->
            for (id in diffs.keys()) {
                val o = raw[id] ?: continue
                val d = diffs.optJSONObject(id) ?: continue
                val attributes = o.getJSONObject("attributes")
                d.optJSONObject("+")?.let { plus ->
                    if (plus.has("s")) o.put("state",plus.string("s"))
                    val stamp = if (plus.has("lc")) plus.optDouble("lc") else plus.optDouble("lu")
                    if (!stamp.isNaN()) o.put("last_updated",isoStamp(stamp))
                    plus.optJSONObject("a")?.let { a -> for (k in a.keys()) attributes.put(k,a.get(k)) }
                }
                d.optJSONObject("-")?.optJSONArray("a")?.let { gone ->
                    for (i in 0 until gone.length()) attributes.remove(gone.optString(i))
                }
                store(id,o,changed)
            }
        }
    }

    private fun store(id: String, o: JSONObject, changed: (String, Thing?, Thing?) -> Unit) {
        val t = parseThing(o)
        if (t == null) {
            raw.remove(id)
            things.remove(id)?.let { changed(id,it,null) }
            return
        }
        raw[id] = o
        val before = things.put(id,t)
        if (before != t) changed(id,before,t)
    }
}
