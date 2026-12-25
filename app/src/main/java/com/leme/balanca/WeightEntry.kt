package com.leme.balanca

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class WeightEntry(
    val timestamp: Long,
    val weight: Double,
    val fat: Double?
)

object WeightStore {
    private const val PREFS = "leme_balanca_prefs"
    private const val KEY_ENTRIES = "entries_json"
    private const val KEY_GOAL = "goal_kg"
    private const val KEY_HEIGHT = "height_cm"
    private const val KEY_LIGHT_THEME = "light_theme"
    private const val KEY_WATER_DATE = "water_date"
    private const val KEY_WATER_ML = "water_ml"

    private val csvFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
    val displayFormat = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("pt", "BR"))
    val shortDateFormat = SimpleDateFormat("dd/MM", Locale("pt", "BR"))
    private val dayKeyFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    fun getGoal(context: Context): Double =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getFloat(KEY_GOAL, 80f).toDouble()

    fun setGoal(context: Context, goalKg: Double) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putFloat(KEY_GOAL, goalKg.toFloat()).apply()
    }

    fun getHeightCm(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_HEIGHT, 180)

    fun setHeightCm(context: Context, heightCm: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY_HEIGHT, heightCm).apply()
    }

    fun isLightTheme(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_LIGHT_THEME, false)

    fun setLightTheme(context: Context, light: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_LIGHT_THEME, light).apply()
    }

    fun getWaterTodayMl(context: Context): Int {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val today = dayKeyFormat.format(Date())
        return if (prefs.getString(KEY_WATER_DATE, "") == today) prefs.getInt(KEY_WATER_ML, 0) else 0
    }

    fun addWaterMl(context: Context, ml: Int): Int {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val today = dayKeyFormat.format(Date())
        val current = if (prefs.getString(KEY_WATER_DATE, "") == today) prefs.getInt(KEY_WATER_ML, 0) else 0
        val next = (current + ml).coerceAtLeast(0)
        prefs.edit().putString(KEY_WATER_DATE, today).putInt(KEY_WATER_ML, next).apply()
        return next
    }

    fun resetWaterToday(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val today = dayKeyFormat.format(Date())
        prefs.edit().putString(KEY_WATER_DATE, today).putInt(KEY_WATER_ML, 0).apply()
    }

    fun loadEntries(context: Context): MutableList<WeightEntry> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_ENTRIES, null)
        if (raw == null) {
            val imported = importInitialCsv(context)
            saveEntries(context, imported)
            return imported
        }
        val list = mutableListOf<WeightEntry>()
        val arr = JSONArray(raw)
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val fat = if (obj.has("fat") && !obj.isNull("fat")) obj.getDouble("fat") else null
            list.add(WeightEntry(obj.getLong("ts"), obj.getDouble("w"), fat))
        }
        list.sortByDescending { it.timestamp }
        // One-time merge of the 5 December 2026 entries from the second screenshot
        if (!prefs.getBoolean("sync_dec_2026_v2", false)) {
            val existingDays = list.map { dayKeyFormat.format(Date(it.timestamp)) }.toMutableSet()
            val extraDates = listOf(
                Triple("2026-12-23 08:00", 85.25, null as Double?),
                Triple("2026-12-19 08:00", 86.8, null as Double?),
                Triple("2026-12-18 08:00", 86.6, null as Double?),
                Triple("2026-12-17 08:00", 86.8, null as Double?),
                Triple("2026-12-12 08:00", 87.1, null as Double?)
            )
            var changed = false
            for ((dt, w, f) in extraDates) {
                val day = dt.substring(0, 10)
                if (day !in existingDays) {
                    val parsed = csvFormat.parse(dt)?.time ?: continue
                    list.add(WeightEntry(parsed, w, f))
                    existingDays.add(day)
                    changed = true
                }
            }
            if (changed) {
                list.sortByDescending { it.timestamp }
                saveEntries(context, list)
            }
            prefs.edit().putBoolean("sync_dec_2026_v2", true).apply()
        }
        return list
    }

    fun saveEntries(context: Context, entries: List<WeightEntry>) {
        val arr = JSONArray()
        for (e in entries) {
            val obj = JSONObject()
            obj.put("ts", e.timestamp)
            obj.put("w", e.weight)
            if (e.fat != null) obj.put("fat", e.fat)
            arr.put(obj)
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ENTRIES, arr.toString())
            .apply()
    }

    fun exportBackupJson(context: Context): String {
        val entries = loadEntries(context)
        val arr = JSONArray()
        for (e in entries) {
            val obj = JSONObject()
            obj.put("ts", e.timestamp)
            obj.put("w", e.weight)
            if (e.fat != null) obj.put("fat", e.fat)
            arr.put(obj)
        }
        val root = JSONObject()
        root.put("app", "Balanca")
        root.put("version", 1)
        root.put("exportedAt", System.currentTimeMillis())
        root.put("goalKg", getGoal(context))
        root.put("heightCm", getHeightCm(context))
        root.put("entries", arr)
        return root.toString(2)
    }

    fun importBackupJson(context: Context, jsonText: String): Int {
        val trimmed = jsonText.trim()
        val arr: JSONArray
        if (trimmed.startsWith("[")) {
            arr = JSONArray(trimmed)
        } else {
            val root = JSONObject(trimmed)
            if (root.has("goalKg") && !root.isNull("goalKg")) {
                val goal = root.optDouble("goalKg", -1.0)
                if (goal > 0) setGoal(context, goal)
            }
            if (root.has("heightCm") && !root.isNull("heightCm")) {
                val height = root.optInt("heightCm", -1)
                if (height in 80..250) setHeightCm(context, height)
            }
            arr = root.getJSONArray("entries")
        }

        val current = loadEntries(context)
        val byTimestamp = linkedMapOf<Long, WeightEntry>()
        for (e in current) byTimestamp[e.timestamp] = e

        var importedCount = 0
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val ts = obj.getLong("ts")
            val w = obj.getDouble("w")
            if (w <= 0) continue
            val fat = if (obj.has("fat") && !obj.isNull("fat")) obj.getDouble("fat") else null
            byTimestamp[ts] = WeightEntry(ts, w, fat)
            importedCount++
        }

        val merged = byTimestamp.values.sortedByDescending { it.timestamp }
        saveEntries(context, merged)
        return importedCount
    }

    private fun importInitialCsv(context: Context): MutableList<WeightEntry> {
        val list = mutableListOf<WeightEntry>()
        try {
            context.assets.open("historico_inicial.csv").use { stream ->
                BufferedReader(InputStreamReader(stream)).useLines { lines ->
                    lines.drop(1).forEach { line ->
                        val parts = line.split(",")
                        if (parts.size >= 2) {
                            val date = csvFormat.parse(parts[0].trim())
                            val w = parts[1].trim().toDoubleOrNull()
                            val fat = if (parts.size >= 3) parts[2].trim().toDoubleOrNull() else null
                            if (date != null && w != null) {
                                list.add(WeightEntry(date.time, w, fat))
                            }
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
        list.sortByDescending { it.timestamp }
        return list
    }
}
