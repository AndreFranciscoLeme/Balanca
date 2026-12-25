package com.leme.balanca

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Intent
import android.content.res.ColorStateList
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    private lateinit var entries: MutableList<WeightEntry>
    private var filterMode: Int = 30 // 1 = Mês atual, 30 = 30 dias, 0 = Tudo
    private val expandedMonths = mutableSetOf<String>()
    private var initializedMonths = false

    private lateinit var chart: WeightChartView
    private lateinit var listContainer: LinearLayout
    private lateinit var tvCurrentWeight: TextView
    private lateinit var tvLastDiff: TextView
    private lateinit var tvGoalInfo: TextView
    private lateinit var tvBmi: TextView
    private lateinit var tvFat: TextView
    private lateinit var tvExtraMetrics: TextView
    private lateinit var tvHistoryTitle: TextView
    private lateinit var tvWaterProgress: TextView
    private lateinit var waterProgressBar: ProgressBar
    private lateinit var btnTheme: MaterialButton
    private lateinit var rootLayout: LinearLayout
    private lateinit var summaryCard: MaterialCardView
    private lateinit var waterCard: MaterialCardView
    private lateinit var chartCard: MaterialCardView
    private lateinit var tvAppTitle: TextView

    private val handler = Handler(Looper.getMainLooper())
    private var scanning = false
    private var bleDialog: AlertDialog? = null
    private var lastBleDebug = ""
    private val seenBleDevices = linkedMapOf<String, String>()
    private val ignoredMfgIds = setOf(0x0075, 0x004C, 0x00E0, 0x0006)

    private val exportBackupLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        try {
            val json = WeightStore.exportBackupJson(this)
            contentResolver.openOutputStream(uri)?.use { out ->
                out.write(json.toByteArray(Charsets.UTF_8))
            } ?: throw IllegalStateException("Não foi possível abrir o arquivo.")
            Toast.makeText(this, "Backup exportado com sucesso!", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Erro ao exportar: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private val importBackupLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        try {
            val text = contentResolver.openInputStream(uri)?.use { input ->
                input.bufferedReader(Charsets.UTF_8).readText()
            } ?: throw IllegalStateException("Não foi possível ler o arquivo.")
            val count = WeightStore.importBackupJson(this, text)
            entries = WeightStore.loadEntries(this)
            refreshUi()
            Toast.makeText(this, "Backup importado ($count medições)!", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Erro ao importar backup: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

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
        tvExtraMetrics = findViewById(R.id.tvExtraMetrics)
        tvHistoryTitle = findViewById(R.id.tvHistoryTitle)
        tvWaterProgress = findViewById(R.id.tvWaterProgress)
        waterProgressBar = findViewById(R.id.waterProgressBar)
        btnTheme = findViewById(R.id.btnTheme)
        rootLayout = findViewById(R.id.rootLayout)
        summaryCard = findViewById(R.id.summaryCard)
        waterCard = findViewById(R.id.waterCard)
        chartCard = findViewById(R.id.chartCard)
        tvAppTitle = findViewById(R.id.tvAppTitle)

        entries = WeightStore.loadEntries(this)

        btnTheme.setOnClickListener {
            WeightStore.setLightTheme(this, !WeightStore.isLightTheme(this))
            applyTheme()
            refreshUi()
        }
        findViewById<MaterialButton>(R.id.btnAddWater).setOnClickListener {
            WeightStore.addWaterMl(this, 250)
            refreshUi()
        }
        findViewById<MaterialButton>(R.id.btnAddWater).setOnLongClickListener {
            WeightStore.resetWaterToday(this)
            Toast.makeText(this, "Água do dia zerada", Toast.LENGTH_SHORT).show()
            refreshUi()
            true
        }
        summaryCard.setOnClickListener {
            showEditProfileDialog()
        }
        applyTheme()

        findViewById<MaterialButton>(R.id.btn7d).setOnClickListener {
            filterMode = 1
            refreshUi()
        }
        findViewById<MaterialButton>(R.id.btn30d).setOnClickListener {
            filterMode = 30
            refreshUi()
        }
        findViewById<MaterialButton>(R.id.btnAll).setOnClickListener {
            filterMode = 0
            refreshUi()
        }
        findViewById<MaterialButton>(R.id.btnAdd).setOnClickListener {
            showAddDialog()
        }
        findViewById<MaterialButton>(R.id.btnBle).setOnClickListener {
            startBleScanWithPermission()
        }
        findViewById<MaterialButton>(R.id.btnUpdate).setOnClickListener {
            checkForUpdate()
        }

        refreshUi()
    }

    private fun startBleScanWithPermission() {
        val perms = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
                perms.add(Manifest.permission.BLUETOOTH_SCAN)
            }
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                perms.add(Manifest.permission.BLUETOOTH_CONNECT)
            }
        }
        if (perms.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, perms.toTypedArray(), 101)
            return
        }
        startBleScan()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 101 && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
            startBleScan()
        } else if (requestCode == 101) {
            Toast.makeText(this, "Permissão Bluetooth necessária para pesar", Toast.LENGTH_SHORT).show()
        }
    }

    @SuppressLint("MissingPermission")
    private fun startBleScan() {
        val btManager = getSystemService(BLUETOOTH_SERVICE) as BluetoothManager
        val adapter = btManager.adapter
        val scanner = adapter?.bluetoothLeScanner
        if (adapter == null || !adapter.isEnabled || scanner == null) {
            Toast.makeText(this, "Ative o Bluetooth do celular", Toast.LENGTH_SHORT).show()
            return
        }
        if (scanning) return
        scanning = true
        lastBleDebug = ""
        seenBleDevices.clear()

        bleDialog = AlertDialog.Builder(this)
            .setTitle("📡 Procurando balança…")
            .setMessage("Suba na balança agora.\nAguardando sinal Bluetooth LE…")
            .setNegativeButton("Parar") { _, _ -> stopBleScan() }
            .setOnDismissListener { stopBleScan() }
            .show()

        val scanSettings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .setMatchMode(ScanSettings.MATCH_MODE_AGGRESSIVE)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            .build()
        scanner.startScan(null, scanSettings, scanCallback)
        handler.postDelayed({
            if (scanning) {
                stopBleScan()
                val msg = if (seenBleDevices.isNotEmpty()) {
                    "Nenhum formato OKOK reconhecido ainda.\nSinais vistos (ignorando relógio/celular):\n\n" +
                        seenBleDevices.values.take(5).joinToString("\n\n")
                } else {
                    "Nenhuma balança detectada em 45 segundos. Tente subir na balança com o app já buscando."
                }
                AlertDialog.Builder(this)
                    .setTitle("Leitura encerrada")
                    .setMessage(msg)
                    .setPositiveButton("OK", null)
                    .show()
            }
        }, 45_000)
    }

    @SuppressLint("MissingPermission")
    private fun stopBleScan() {
        if (!scanning) return
        scanning = false
        try {
            val btManager = getSystemService(BLUETOOTH_SERVICE) as BluetoothManager
            btManager.adapter?.bluetoothLeScanner?.stopScan(scanCallback)
        } catch (_: Exception) {
        }
    }

    private val scanCallback = object : ScanCallback() {
        @SuppressLint("MissingPermission")
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val record = result.scanRecord ?: return
            val addr = result.device?.address ?: ""
            val name = result.device?.name ?: record.deviceName ?: ""
            val isTargetScale = addr.equals("08:B8:D0:16:8F:31", ignoreCase = true) ||
                name.contains("OKOK", true) ||
                name.contains("Chipsea", true)

            val mfgData = record.manufacturerSpecificData
            if (isTargetScale) {
                val rawHex = record.bytes?.take(32)?.joinToString(" ") { String.format("%02X", it) } ?: ""
                seenBleDevices["TARGET"] = "Nome: ${name.ifBlank { "(sem nome)" }} | MAC: $addr\nRaw: $rawHex"
                lastBleDebug = seenBleDevices["TARGET"] ?: ""
                runOnUiThread {
                    bleDialog?.setMessage("✅ Balança OKOK C0 detectada!\nAguardando estabilizar o peso…")
                }
            }
            if (mfgData != null && mfgData.size() > 0) {
                for (i in 0 until mfgData.size()) {
                    val key = mfgData.keyAt(i)
                    val bytes = mfgData.valueAt(i) ?: continue
                    if (!isTargetScale && (key in ignoredMfgIds || name.contains("Galaxy", true))) continue
                    val hex = bytes.joinToString(" ") { String.format("%02X", it) }
                    val idKey = String.format("0x%04X", key)
                    if (isTargetScale || name.contains("Scale", true) || key == 0x43C0 || bytes.size >= 8) {
                        val info = "Nome: ${name.ifBlank { "(sem nome)" }} | MAC: $addr | ID: $idKey\nBytes: $hex"
                        seenBleDevices[idKey] = info
                        lastBleDebug = info
                    }
                    // Decodificação OKOK C0 (qualquer byte de estado: 0x33C0, 0x43C0, etc.)
                    // Exemplo real capturado: 0x33C0 | 21 25 17 70 0A 01 25 08 B8 D0 16 8F 31 -> 0x2125 = 8485 -> 84.85 kg
                    if (((key and 0xFF) == 0xC0 || isTargetScale) && bytes.size >= 4) {
                        val rawBe = ((bytes[0].toInt() and 0xFF) shl 8) or (bytes[1].toInt() and 0xFF)
                        val w = rawBe / 100.0
                        if (w in 20.0..200.0) {
                            runOnUiThread {
                                stopBleScan()
                                bleDialog?.dismiss()
                                entries.add(0, WeightEntry(System.currentTimeMillis(), w, null))
                                WeightStore.saveEntries(this@MainActivity, entries)
                                refreshUi()
                                Toast.makeText(
                                    this@MainActivity,
                                    String.format(Locale("pt", "BR"), "Peso capturado: %.2f kg", w),
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                            return
                        }
                    }

                    // Decodificação padrão OKOK/Chipsea (2 bytes de peso em big-endian / 100.0)
                    if (bytes.size >= 10 && (name.contains("OKOK", true) || name.contains("Chipsea", true) || key == 0x0131 || key == 0xC000)) {
                        val raw = ((bytes[2].toInt() and 0xFF) shl 8) or (bytes[3].toInt() and 0xFF)
                        val w = raw / 100.0
                        if (w in 20.0..200.0) {
                            runOnUiThread {
                                stopBleScan()
                                bleDialog?.dismiss()
                                entries.add(0, WeightEntry(System.currentTimeMillis(), w, null))
                                WeightStore.saveEntries(this@MainActivity, entries)
                                refreshUi()
                                Toast.makeText(
                                    this@MainActivity,
                                    String.format(Locale("pt", "BR"), "Peso registrado: %.2f kg", w),
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                            return
                        }
                    }
                }
            }
        }
    }

    private fun checkForUpdate() {
        Toast.makeText(this, "Verificando atualização…", Toast.LENGTH_SHORT).show()
        thread {
            try {
                val conn = URL("https://api.github.com/repos/AndreFranciscoLeme/Balanca/releases/latest")
                    .openConnection() as HttpURLConnection
                conn.setRequestProperty("User-Agent", "BalancaApp")
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                if (conn.responseCode != 200) {
                    runOnUiThread {
                        Toast.makeText(this, "Nenhuma versão publicada ainda.", Toast.LENGTH_SHORT).show()
                    }
                    return@thread
                }
                val json = JSONObject(conn.inputStream.bufferedReader().readText())
                val tag = json.optString("tag_name", "").removePrefix("v")
                val current = packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0"
                val assets = json.optJSONArray("assets")
                var apkUrl = json.optString("html_url", "")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val a = assets.getJSONObject(i)
                        if (a.optString("name").endsWith(".apk")) {
                            apkUrl = a.optString("browser_download_url")
                            break
                        }
                    }
                }
                runOnUiThread {
                    if (tag.isNotEmpty() && tag != current) {
                        AlertDialog.Builder(this)
                            .setTitle("Nova versão: v$tag")
                            .setMessage("Você está na v$current. Deseja baixar a v$tag?")
                            .setPositiveButton("Baixar e instalar") { _, _ ->
                                downloadAndInstallApk(apkUrl, tag)
                            }
                            .setNegativeButton("Agora não", null)
                            .show()
                    } else {
                        Toast.makeText(this, "Você já está na última versão (v$current)!", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (_: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Erro ao verificar atualização.", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun downloadAndInstallApk(apkUrl: String, tag: String) {
        val dlg = AlertDialog.Builder(this)
            .setTitle("Baixando v$tag…")
            .setMessage("Aguarde alguns segundos…")
            .setCancelable(false)
            .show()

        thread {
            try {
                val outFile = File(cacheDir, "balanca-update.apk")
                if (outFile.exists()) outFile.delete()
                val conn = URL(apkUrl).openConnection() as HttpURLConnection
                conn.instanceFollowRedirects = true
                conn.connectTimeout = 15000
                conn.readTimeout = 30000
                conn.inputStream.use { input ->
                    outFile.outputStream().use { output -> input.copyTo(output) }
                }
                val apkUri = FileProvider.getUriForFile(this, "$packageName.fileprovider", outFile)
                runOnUiThread {
                    dlg.dismiss()
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(apkUri, "application/vnd.android.package-archive")
                        addFlags(
                            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_CLEAR_TOP
                        )
                    }
                    startActivity(intent)
                    finish()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    dlg.dismiss()
                    Toast.makeText(this, "Erro ao baixar: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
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

            // Métricas de bioimpedância estimadas (homem, 180cm, 35 anos)
            val heightCm = WeightStore.getHeightCm(this)
            val age = 35
            val bmr = (10.0 * latest.weight) + (6.25 * heightCm) - (5.0 * age) + 5.0
            val fatPct = latest.fat ?: ((1.20 * bmi) + (0.23 * age) - 16.2).coerceIn(5.0, 50.0)
            val leanMass = latest.weight * (1.0 - (fatPct / 100.0))
            val waterPct = ((leanMass * 0.73) / latest.weight) * 100.0
            val waterLiters = latest.weight * 0.035
            val waterGoalMl = (waterLiters * 1000.0).toInt().coerceAtLeast(1)
            val waterTodayMl = WeightStore.getWaterTodayMl(this)
            val muscleKg = leanMass * 0.56
            tvExtraMetrics.text = String.format(
                Locale("pt", "BR"),
                "Água %.1f%% (%.1f L/dia)  •  TMB %.0f kcal  •  Músculo %.1f kg",
                waterPct, waterLiters, bmr, muscleKg
            )
            tvWaterProgress.text = String.format(
                Locale("pt", "BR"),
                "Água hoje: %.2f / %.1f L",
                waterTodayMl / 1000.0, waterLiters
            )
            waterProgressBar.progress = ((waterTodayMl * 100) / waterGoalMl).coerceIn(0, 100)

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

        val monthKeyFmt = SimpleDateFormat("yyyy-MM", Locale.US)
        val monthTitleFmt = SimpleDateFormat("MMMM yyyy", Locale("pt", "BR"))
        val currentMonthKey = monthKeyFmt.format(System.currentTimeMillis())

        val filteredForChart = when (filterMode) {
            1 -> {
                val monthEntries = entries.filter { monthKeyFmt.format(it.timestamp) == currentMonthKey }
                if (monthEntries.isNotEmpty()) monthEntries else entries.take(10)
            }
            30 -> {
                val now = entries.firstOrNull()?.timestamp ?: System.currentTimeMillis()
                val cutoff = now - 30 * 86_400_000L
                entries.filter { it.timestamp >= cutoff }
            }
            else -> entries
        }

        chart.setData(filteredForChart, goal)

        val isLight = WeightStore.isLightTheme(this)
        val activeBg = Color.parseColor(if (isLight) "#D4A037" else "#00D1B2")
        val inactiveBg = Color.parseColor(if (isLight) "#FFFFFF" else "#253640")
        val activeTxt = Color.parseColor(if (isLight) "#FFFFFF" else "#071014")
        val inactiveTxt = Color.parseColor(if (isLight) "#0F172A" else "#F1F5F9")
        listOf(
            R.id.btn7d to 1,
            R.id.btn30d to 30,
            R.id.btnAll to 0
        ).forEach { (id, mode) ->
            val selected = filterMode == mode
            findViewById<MaterialButton>(id).apply {
                backgroundTintList = ColorStateList.valueOf(if (selected) activeBg else inactiveBg)
                setTextColor(if (selected) activeTxt else inactiveTxt)
            }
        }

        if (!initializedMonths) {
            initializedMonths = true
            expandedMonths.clear()
            if (entries.any { monthKeyFmt.format(it.timestamp) == currentMonthKey }) {
                expandedMonths.add(currentMonthKey)
            } else {
                entries.firstOrNull()?.let { expandedMonths.add(monthKeyFmt.format(it.timestamp)) }
            }
        }

        val grouped = entries.groupBy { monthKeyFmt.format(it.timestamp) }
            .toSortedMap(compareByDescending { it })

        tvHistoryTitle.text = "Marcações por mês (${entries.size} no total)"
        listContainer.removeAllViews()

        grouped.forEach { (key, monthList) ->
            val isExpanded = expandedMonths.contains(key)
            val cal = Calendar.getInstance().apply { timeInMillis = monthList.first().timestamp }
            val titleRaw = monthTitleFmt.format(cal.time)
            val title = titleRaw.replaceFirstChar { it.uppercase() }
            val arrow = if (isExpanded) "▾" else "▸"

            val light = WeightStore.isLightTheme(this)
            val hBg = if (light) Color.WHITE else Color.parseColor("#151E22")
            val accentCol = Color.parseColor(if (light) "#D4A037" else "#00D1B2")
            val hBorder = if (isExpanded) accentCol else Color.parseColor(if (light) "#E6E8EE" else "#243238")
            val hTxt = if (isExpanded) accentCol else Color.parseColor(if (light) "#0F172A" else "#F1F5F9")
            val hSub = Color.parseColor(if (light) "#64748B" else "#8FA3B0")

            val header = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(28, 20, 28, 20)
                background = GradientDrawable().apply {
                    setColor(hBg)
                    cornerRadius = 20f
                    setStroke(2, hBorder)
                }
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                lp.bottomMargin = 12
                layoutParams = lp
                setOnClickListener {
                    if (expandedMonths.contains(key)) expandedMonths.remove(key) else expandedMonths.add(key)
                    refreshUi()
                }
            }
            header.addView(TextView(this).apply {
                text = "$arrow  $title"
                setTextColor(hTxt)
                textSize = 15f
                paint.isFakeBoldText = true
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            header.addView(TextView(this).apply {
                text = "${monthList.size} pesagens"
                setTextColor(hSub)
                textSize = 12f
            })
            listContainer.addView(header)

            if (isExpanded) {
                monthList.forEachIndexed { idx, entry ->
                    val prev = monthList.getOrNull(idx + 1)
                    val delta = if (prev != null) entry.weight - prev.weight else null
                    listContainer.addView(buildRow(entry, delta))
                }
            }
        }

        val footerLight = WeightStore.isLightTheme(this)
        val backupRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 20, 0, 4)
        }
        val btnBgColor = Color.parseColor(if (footerLight) "#FFFFFF" else "#151E22")
        val btnBorderColor = Color.parseColor(if (footerLight) "#E6E8EE" else "#243238")
        val btnTxtColor = Color.parseColor(if (footerLight) "#0F172A" else "#F1F5F9")
        val density = resources.displayMetrics.density

        val btnExport = MaterialButton(this).apply {
            text = "Exportar backup"
            textSize = 12f
            isAllCaps = false
            cornerRadius = (12 * density).toInt()
            backgroundTintList = ColorStateList.valueOf(btnBgColor)
            setTextColor(btnTxtColor)
            strokeColor = ColorStateList.valueOf(btnBorderColor)
            strokeWidth = (1 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(0, (40 * density).toInt(), 1f).apply {
                marginEnd = (6 * density).toInt()
            }
            setOnClickListener {
                val dateStr = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(System.currentTimeMillis())
                exportBackupLauncher.launch("balanca-backup-$dateStr.json")
            }
        }
        val btnImport = MaterialButton(this).apply {
            text = "Importar backup"
            textSize = 12f
            isAllCaps = false
            cornerRadius = (12 * density).toInt()
            backgroundTintList = ColorStateList.valueOf(btnBgColor)
            setTextColor(btnTxtColor)
            strokeColor = ColorStateList.valueOf(btnBorderColor)
            strokeWidth = (1 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(0, (40 * density).toInt(), 1f).apply {
                marginStart = (6 * density).toInt()
            }
            setOnClickListener {
                importBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
            }
        }
        backupRow.addView(btnExport)
        backupRow.addView(btnImport)
        listContainer.addView(backupRow)

        val btnReset = MaterialButton(this).apply {
            text = "Zerar aplicativo"
            textSize = 12f
            isAllCaps = false
            cornerRadius = (12 * density).toInt()
            backgroundTintList = ColorStateList.valueOf(btnBgColor)
            setTextColor(Color.parseColor("#EF4444"))
            strokeColor = ColorStateList.valueOf(btnBorderColor)
            strokeWidth = (1 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (40 * density).toInt()
            ).apply {
                topMargin = (8 * density).toInt()
            }
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Zerar aplicativo?")
                    .setMessage("Isso vai apagar todas as pesagens e a água de hoje. Exporte um backup antes se quiser guardar os dados.")
                    .setPositiveButton("Zerar tudo") { _, _ ->
                        WeightStore.clearAllData(this@MainActivity)
                        entries.clear()
                        refreshUi()
                        Toast.makeText(this@MainActivity, "Aplicativo zerado!", Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("Cancelar", null)
                    .show()
            }
        }
        listContainer.addView(btnReset)

        val appVersion = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "3.4"
        } catch (_: Exception) {
            "3.4"
        }
        listContainer.addView(TextView(this).apply {
            text = "Balança • v$appVersion"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(if (footerLight) "#64748B" else "#8FA3B0"))
            setPadding(0, 18, 0, 20)
        })
    }

    private fun buildRow(entry: WeightEntry, delta: Double?): LinearLayout {
        val light = WeightStore.isLightTheme(this)
        val rowBg = if (light) Color.WHITE else Color.parseColor("#151E22")
        val rowBorder = Color.parseColor(if (light) "#E6E8EE" else "#243238")
        val rowTxt = Color.parseColor(if (light) "#0F172A" else "#F1F5F9")
        val rowSub = Color.parseColor(if (light) "#64748B" else "#8FA3B0")

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(32, 24, 32, 24)
            background = GradientDrawable().apply {
                setColor(rowBg)
                cornerRadius = 24f
                setStroke(2, rowBorder)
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
            setTextColor(rowTxt)
            textSize = 14f
        })
        if (entry.fat != null) {
            left.addView(TextView(this).apply {
                text = String.format(Locale("pt", "BR"), "Gordura: %.1f%%", entry.fat)
                setTextColor(rowSub)
                textSize = 12f
            })
        }

        val right = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
        }
        right.addView(TextView(this).apply {
            text = String.format(Locale("pt", "BR"), "%.2f kg", entry.weight)
            setTextColor(rowTxt)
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

        val confirmDelete = {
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
        }

        val btnDelete = TextView(this).apply {
            text = "🗑️"
            textSize = 18f
            setPadding(24, 12, 8, 12)
            setOnClickListener { confirmDelete() }
        }

        row.addView(left)
        row.addView(right)
        row.addView(btnDelete)

        row.setOnLongClickListener {
            confirmDelete()
            true
        }

        return row
    }

    private fun applyTheme() {
        val light = WeightStore.isLightTheme(this)
        val bg = if (light) Color.parseColor("#F3F4F7") else Color.parseColor("#0B1114")
        val card = if (light) Color.WHITE else Color.parseColor("#151E22")
        val border = if (light) Color.parseColor("#E6E8EE") else Color.parseColor("#243238")
        val txtPrimary = if (light) Color.parseColor("#0F172A") else Color.parseColor("#F1F5F9")
        val txtSecondary = if (light) Color.parseColor("#64748B") else Color.parseColor("#8FA3B0")
        val extraBg = if (light) Color.parseColor("#F7F8FA") else Color.parseColor("#111A1E")

        rootLayout.setBackgroundColor(bg)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = light
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightNavigationBars = light

        summaryCard.setCardBackgroundColor(card)
        summaryCard.strokeColor = border
        waterCard.setCardBackgroundColor(card)
        waterCard.strokeColor = border
        chartCard.setCardBackgroundColor(card)
        chartCard.strokeColor = border
        chart.setTheme(light)

        val chipBg = if (light) Color.parseColor("#FFFFFF") else Color.parseColor("#253640")
        val chipTxt = if (light) Color.parseColor("#0F172A") else Color.parseColor("#F1F5F9")
        listOf(R.id.btn7d, R.id.btn30d, R.id.btnAll, R.id.btnBle, R.id.btnUpdate, R.id.btnTheme).forEach { id ->
            findViewById<MaterialButton>(id).apply {
                backgroundTintList = ColorStateList.valueOf(chipBg)
                setTextColor(chipTxt)
                strokeColor = ColorStateList.valueOf(border)
                strokeWidth = if (light) (1 * resources.displayMetrics.density).toInt() else 0
            }
        }

        tvAppTitle.setTextColor(txtPrimary)
        tvCurrentWeight.setTextColor(txtPrimary)
        tvBmi.setTextColor(txtPrimary)
        tvFat.setTextColor(txtSecondary)
        tvExtraMetrics.setTextColor(txtSecondary)
        tvExtraMetrics.setBackgroundColor(extraBg)
        tvWaterProgress.setTextColor(txtPrimary)
        tvHistoryTitle.setTextColor(txtSecondary)
        btnTheme.text = ""
    }

    private fun showEditProfileDialog() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }
        val etGoal = EditText(this).apply {
            hint = "Meta de peso (kg)"
            setText(String.format(Locale.US, "%.1f", WeightStore.getGoal(this@MainActivity)))
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        }
        val etHeight = EditText(this).apply {
            hint = "Altura (cm)"
            setText(WeightStore.getHeightCm(this@MainActivity).toString())
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        layout.addView(etGoal)
        layout.addView(etHeight)

        AlertDialog.Builder(this)
            .setTitle("Meta e Altura")
            .setView(layout)
            .setPositiveButton("Salvar") { _, _ ->
                etGoal.text.toString().replace(",", ".").toDoubleOrNull()?.let {
                    if (it > 0) WeightStore.setGoal(this, it)
                }
                etHeight.text.toString().toIntOrNull()?.let {
                    if (it in 80..250) WeightStore.setHeightCm(this, it)
                }
                refreshUi()
            }
            .setNegativeButton("Cancelar", null)
            .show()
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
