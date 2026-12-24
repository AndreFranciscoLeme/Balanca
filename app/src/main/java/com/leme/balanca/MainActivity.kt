package com.leme.balanca

import android.app.AlertDialog
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var entries: MutableList<WeightEntry>
    private var filterDays: Int = 0 // 0 = Tudo

    private lateinit var chart: WeightChartView
    private lateinit var listContainer: LinearLayout
    private lateinit var tvCurrentWeight: TextView
    private lateinit var tvLastDiff: TextView
    private lateinit var tvGoalInfo: TextView
    private lateinit var tvBmi: TextView
    private lateinit var tvFat: TextView
    private lateinit var tvHistoryTitle: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        chart = findViewById(R.id.weightChart)
        listContainer = findViewById(R.id.listContainer)
        tvCurrentWeight = findViewById(R.id.tvCurrentWeight)
        tvLastDiff = findViewById(R.id.tvLastDiff)
        tvGoalInfo = findViewById(R.id.tvGoalInfo)
        tvBmi = findViewById(R.id.tvBmi)
        tvFat = findViewById(R.id.tvFat)
        tvHistoryTitle = findViewById(R.id.tvHistoryTitle)

        entries = WeightStore.loadEntries(this)

        findViewById<MaterialButton>(R.id.btn7d).setOnClickListener {
            filterDays = 7
            refreshUi()
        }
        findViewById<MaterialButton>(R.id.btn30d).setOnClickListener {
            filterDays = 30
            refreshUi()
        }
        findViewById<MaterialButton>(R.id.btnAll).setOnClickListener {
            filterDays = 0
            refreshUi()
        }
        findViewById<MaterialButton>(R.id.btnAdd).setOnClickListener {
            showAddDialog()
        }

        refreshUi()
    }

    private fun refreshUi() {
        entries.sortByDescending { it.timestamp }
        val goal = WeightStore.getGoal(this)
        val heightM = WeightStore.getHeightCm(this) / 100.0

        val latest = entries.firstOrNull()
        if (latest != null) {
            tvCurrentWeight.text = String.format(Locale("pt", "BR"), "%.2f kg", latest.weight)
            val bmi = latest.weight / (heightM * heightM)
            tvBmi.text = String.format(Locale("pt", "BR"), "IMC: %.1f", bmi)
            val diffGoal = latest.weight - goal
            tvGoalInfo.text = if (diffGoal > 0) {
                String.format(Locale("pt", "BR"), "Faltam %.2f kg", diffGoal)
            } else {
                "Meta batida!"
            }
            tvFat.text = if (latest.fat != null) {
                String.format(Locale("pt", "BR"), "Gordura: %.1f%%", latest.fat)
            } else {
                "Gordura: --"
            }

            if (entries.size > 1) {
                val prev = entries[1]
                val delta = latest.weight - prev.weight
                val sign = if (delta > 0) "+" else ""
                tvLastDiff.text = String.format(Locale("pt", "BR"), "%s%.2f kg vs anterior", sign, delta)
                tvLastDiff.setTextColor(if (delta <= 0) getColor(R.color.good) else getColor(R.color.bad))
            } else {
                tvLastDiff.text = "Primeira medição"
            }
        }

        val now = entries.firstOrNull()?.timestamp ?: System.currentTimeMillis()
        val filtered = if (filterDays == 0) {
            entries
        } else {
            val cutoff = now - filterDays * 86_400_000L
            entries.filter { it.timestamp >= cutoff }
        }

        chart.setData(filtered, goal)
        tvHistoryTitle.text = "Marcações (${filtered.size})"

        listContainer.removeAllViews()
        filtered.forEachIndexed { idx, entry ->
            val prev = filtered.getOrNull(idx + 1)
            val delta = if (prev != null) entry.weight - prev.weight else null
            listContainer.addView(buildRow(entry, delta))
        }
    }

    private fun buildRow(entry: WeightEntry, delta: Double?): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(32, 24, 32, 24)
            background = GradientDrawable().apply {
                setColor(getColor(R.color.card_dark))
                cornerRadius = 24f
                setStroke(2, getColor(R.color.card_border))
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.bottomMargin = 14
            layoutParams = lp
        }

        val left = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        left.addView(TextView(this).apply {
            text = WeightStore.displayFormat.format(entry.timestamp)
            setTextColor(getColor(R.color.text_primary))
            textSize = 14f
        })
        if (entry.fat != null) {
            left.addView(TextView(this).apply {
                text = String.format(Locale("pt", "BR"), "Gordura: %.1f%%", entry.fat)
                setTextColor(getColor(R.color.text_secondary))
                textSize = 12f
            })
        }

        val right = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
        }
        right.addView(TextView(this).apply {
            text = String.format(Locale("pt", "BR"), "%.2f kg", entry.weight)
            setTextColor(getColor(R.color.text_primary))
            textSize = 16f
            paint.isFakeBoldText = true
        })
        if (delta != null) {
            val sign = if (delta > 0) "+" else ""
            right.addView(TextView(this).apply {
                text = String.format(Locale("pt", "BR"), "%s%.2f kg", sign, delta)
                setTextColor(if (delta <= 0) getColor(R.color.good) else getColor(R.color.bad))
                textSize = 12f
            })
        }

        row.addView(left)
        row.addView(right)

        row.setOnLongClickListener {
            AlertDialog.Builder(this)
                .setTitle("Excluir medição?")
                .setMessage("${WeightStore.displayFormat.format(entry.timestamp)} • ${String.format(Locale("pt", "BR"), "%.2f kg", entry.weight)}")
                .setPositiveButton("Excluir") { _, _ ->
                    entries.remove(entry)
                    WeightStore.saveEntries(this, entries)
                    refreshUi()
                }
                .setNegativeButton("Cancelar", null)
                .show()
            true
        }

        return row
    }

    private fun showAddDialog() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }
        val etWeight = EditText(this).apply {
            hint = "Peso em kg (ex: 85.4)"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setTextColor(Color.WHITE)
        }
        val etFat = EditText(this).apply {
            hint = "Gordura % (opcional)"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setTextColor(Color.WHITE)
        }
        layout.addView(etWeight)
        layout.addView(etFat)

        AlertDialog.Builder(this)
            .setTitle("Nova pesagem")
            .setView(layout)
            .setPositiveButton("Salvar") { _, _ ->
                val w = etWeight.text.toString().replace(",", ".").toDoubleOrNull()
                val f = etFat.text.toString().replace(",", ".").toDoubleOrNull()
                if (w != null && w > 0) {
                    entries.add(0, WeightEntry(System.currentTimeMillis(), w, f))
                    WeightStore.saveEntries(this, entries)
                    refreshUi()
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }
}
