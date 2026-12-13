package dev.astriavr.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Browser settings shared by the browser, the VR home and the phone Ajustes: home page, favorites, pins, favicons. */
object BrowserPrefs {
    const val DEFAULT_HOME = "https://www.google.com/"
    const val MAX_PINNED = 3
    private fun prefs(context: Context) = context.getSharedPreferences("astriavr-browser", Context.MODE_PRIVATE)

    fun home(context: Context): String = prefs(context).getString("home_url", null)?.takeIf { it.startsWith("http") } ?: DEFAULT_HOME
    fun setHome(context: Context, url: String) { prefs(context).edit().putString("home_url", url).apply() }

    fun askOptics(context: Context) = prefs(context).getBoolean("ask_optics", false)
    fun setAskOptics(context: Context, ask: Boolean) { prefs(context).edit().putBoolean("ask_optics", ask).apply() }

    fun readList(context: Context, key: String): MutableList<Pair<String, String>> {
        val array = runCatching { JSONArray(prefs(context).getString(key, "[]")) }.getOrDefault(JSONArray())
        val out = mutableListOf<Pair<String, String>>()
        for (i in 0 until array.length()) array.optJSONObject(i)?.let { out.add(it.optString("t") to it.optString("u")) }
        return out
    }
    fun writeList(context: Context, key: String, list: List<Pair<String, String>>) {
        val array = JSONArray()
        for ((t, u) in list) array.put(JSONObject().put("t", t).put("u", u))
        prefs(context).edit().putString(key, array.toString()).apply()
    }

    fun favorites(context: Context) = readList(context, "favorites")
    fun pinned(context: Context) = readList(context, "pinned").take(MAX_PINNED)
    fun isPinned(context: Context, url: String) = pinned(context).any { it.second == url }

    /** Pins or unpins. Returns the new pinned count, or -1 when already full. */
    fun togglePin(context: Context, title: String, url: String): Int {
        val list = pinned(context).toMutableList()
        if (list.any { it.second == url }) list.removeAll { it.second == url }
        else { if (list.size >= MAX_PINNED) return -1; list.add(title to url) }
        writeList(context, "pinned", list)
        return list.size
    }

    /** Short name for a page: its host without "www.". */
    fun host(url: String): String = (Uri.parse(url).host ?: url).removePrefix("www.")

    private fun iconFile(context: Context, url: String): File =
        File(File(context.filesDir, "favicons"), Integer.toHexString(host(url).hashCode()) + ".png")
    fun saveIcon(context: Context, url: String, icon: Bitmap) {
        runCatching {
            val file = iconFile(context, url); file.parentFile?.mkdirs()
            file.outputStream().use { icon.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
    fun icon(context: Context, url: String): Bitmap? = runCatching {
        val file = iconFile(context, url); if (file.exists()) BitmapFactory.decodeFile(file.path) else null
    }.getOrNull()
}
