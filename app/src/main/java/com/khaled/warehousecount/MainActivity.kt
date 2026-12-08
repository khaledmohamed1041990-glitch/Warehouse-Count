package com.khaled.warehousecount

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import com.google.zxing.integration.android.IntentIntegrator
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {
    private lateinit var db: InventoryDb
    private lateinit var currentLocation: TextView
    private lateinit var stats: TextView
    private lateinit var list: LinearLayout
    private lateinit var search: EditText
    private var activeLocation: String = ""
    private val prefs by lazy { getSharedPreferences("warehouse_count", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = InventoryDb(this)
        activeLocation = prefs.getString("active_location", "") ?: ""
        buildScreen()
        refresh()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun text(value: String, size: Float = 16f, bold: Boolean = false): TextView = TextView(this).apply {
        text = value; textSize = size; setTextColor(0xFF1D2D38.toInt()); if (bold) setTypeface(null, Typeface.BOLD)
    }
    private fun button(label: String, action: () -> Unit): Button = Button(this).apply { text = label; isAllCaps = false; setOnClickListener { action() } }

    private fun buildScreen() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(8)); setBackgroundColor(0xFFF4F7F9.toInt()) }
        val title = text("WAREHOUSE COUNT", 21f, true).apply { setTextColor(0xFF173B57.toInt()) }
        root.addView(title)
        root.addView(text("Offline inventory scanner", 13f).apply { setTextColor(0xFF607482.toInt()) })
        val locCard = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(12), dp(14), dp(12)); setBackgroundColor(0xFFE4F1EC.toInt()) }
        locCard.addView(text("CURRENT LOCATION", 12f, true).apply { setTextColor(0xFF28664F.toInt()) })
        currentLocation = text("Not selected", 25f, true).apply { setTextColor(0xFF155D45.toInt()) }
        locCard.addView(currentLocation)
        root.addView(locCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        val scanRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        scanRow.addView(button("Scan Location") { scanCode("LOCATION") }, LinearLayout.LayoutParams(0, dp(52), 1f).apply { rightMargin = dp(5) })
        scanRow.addView(button("Scan Part Number") { if (activeLocation.isBlank()) toast("Scan a location first") else scanCode("PART") }, LinearLayout.LayoutParams(0, dp(52), 1f).apply { leftMargin = dp(5) })
        root.addView(scanRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        root.addView(button("Change / Clear Current Location") { clearLocation() }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(2) })
        stats = text("0 part numbers  •  Total quantity: 0", 13f, true).apply { setPadding(0, dp(14), 0, dp(8)) }
        root.addView(stats)
        search = EditText(this).apply { hint = "Search location or part number"; singleLine = true; textSize = 14f; setPadding(dp(10), 0, dp(10), 0) }
        root.addView(search, LinearLayout.LayoutParams(-1, dp(46)))
        search.addTextChangedListener(SimpleWatcher { refreshList() })
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(button("Export CSV") { exportCsv() }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { rightMargin = dp(4) })
        actions.addView(button("Refresh") { refresh() }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = dp(4) })
        root.addView(actions)
        val scroll = ScrollView(this)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(list)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(6) })
        setContentView(root)
    }

    private fun scanCode(mode: String) {
        val integrator = IntentIntegrator(this)
        integrator.setDesiredBarcodeFormats(IntentIntegrator.ALL_CODE_TYPES)
        integrator.setPrompt(if (mode == "LOCATION") "Scan 8-digit location" else "Scan part number")
        integrator.setBeepEnabled(true)
        integrator.setOrientationLocked(false)
        integrator.initiateScan()
        pendingMode = mode
    }
    private var pendingMode = ""
    @Deprecated("Deprecated in Android API; retained for ZXing integration")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val result = IntentIntegrator.parseActivityResult(requestCode, resultCode, data)
        if (result != null) {
            val raw = result.contents
            if (raw != null) handleScan(pendingMode, raw.trim())
            return
        }
        super.onActivityResult(requestCode, resultCode, data)
    }

    private fun handleScan(mode: String, raw: String) {
        if (mode == "LOCATION") {
            if (!raw.matches(Regex("[0-9]{8}"))) { toast("Invalid location: exactly 8 digits required"); return }
            if (raw != activeLocation) {
                activeLocation = raw
                prefs.edit().putString("active_location", activeLocation).apply()
                refresh()
                toast("Current location changed to $raw. Previous records were kept.")
            } else toast("Same location confirmed")
        } else {
            if (activeLocation.isBlank()) { toast("Scan a location first"); return }
            val part = raw.uppercase(Locale.ROOT)
            if (!part.matches(Regex("[A-Z][A-Z0-9]*"))) { toast("Invalid part number. Start with a letter; use letters and numbers only."); return }
            val existing = db.all().firstOrNull { it.location == activeLocation && it.part == part }
            if (existing != null) {
                db.addOrIncrement(activeLocation, part, 1)
                toast("$part quantity increased to ${existing.quantity + 1}")
                refresh()
            } else askFirstQuantity(part)
        }
    }

    private fun askFirstQuantity(part: String) {
        val input = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; setText("1"); selectAll(); hint = "Enter counted quantity" }
        AlertDialog.Builder(this).setTitle("New part: $part").setMessage("Enter the initial counted quantity").setView(input)
            .setPositiveButton("Save") { _, _ ->
                val qty = input.text.toString().toIntOrNull()
                if (qty == null || qty <= 0) toast("Quantity must be a positive whole number")
                else { db.addOrIncrement(activeLocation, part, qty); refresh(); toast("$part saved: $qty") }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun clearLocation() {
        if (activeLocation.isBlank()) return
        AlertDialog.Builder(this).setTitle("Change current location?")
            .setMessage("The current location will be cleared. Existing inventory records will remain saved.")
            .setPositiveButton("Clear") { _, _ -> activeLocation = ""; prefs.edit().remove("active_location").apply(); refresh() }
            .setNegativeButton("Cancel", null).show()
    }

    private fun refresh() {
        currentLocation.text = if (activeLocation.isBlank()) "Not selected" else activeLocation
        stats.text = "${db.countRows()} part numbers  •  Total quantity: ${db.totalQty()}"
        refreshList()
    }
    private fun refreshList() {
        if (!::list.isInitialized) return
        list.removeAllViews()
        val rows = db.all(search.text?.toString() ?: "").asReversed()
        if (rows.isEmpty()) { list.addView(text("No inventory records yet", 14f).apply { gravity = Gravity.CENTER; setPadding(0, dp(24), 0, dp(24)) }); return }
        rows.forEach { row ->
            val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(10), dp(12), dp(8)); setBackgroundColor(0xFFFFFFFF.toInt()) }
            card.addView(text("${row.part}    × ${row.quantity}", 17f, true))
            card.addView(text("Location: ${row.location}", 13f).apply { setTextColor(0xFF607482.toInt()) })
            val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            controls.addView(button("Edit quantity") { editQuantity(row) }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(4) })
            controls.addView(button("Delete") { confirmDelete(row) }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { leftMargin = dp(4) })
            card.addView(controls)
            list.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) })
        }
    }
    private fun editQuantity(row: InventoryRow) {
        val input = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; setText(row.quantity.toString()); selectAll() }
        AlertDialog.Builder(this).setTitle("Edit ${row.part}").setMessage("Location: ${row.location}").setView(input)
            .setPositiveButton("Save") { _, _ -> val q = input.text.toString().toIntOrNull(); if (q == null || q <= 0) toast("Quantity must be greater than zero") else { db.updateQuantity(row.id, q); refresh() } }
            .setNegativeButton("Cancel", null).show()
    }
    private fun confirmDelete(row: InventoryRow) {
        AlertDialog.Builder(this).setTitle("Delete record?").setMessage("${row.part} at ${row.location}")
            .setPositiveButton("Delete") { _, _ -> db.delete(row.id); refresh() }.setNegativeButton("Cancel", null).show()
    }
    private fun exportCsv() {
        val rows = db.all()
        if (rows.isEmpty()) { toast("No records to export"); return }
        try {
            val file = File(cacheDir, "warehouse_count_${SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())}.csv")
            FileWriter(file).use { out ->
                out.append("Location,Part Number,Quantity,Last Updated\n")
                rows.forEach { r -> out.append("${r.location},${r.part},${r.quantity},${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(r.updatedAt))}\n") }
            }
            val uri = FileProvider.getUriForFile(this, "$packageName.provider", file)
            val share = Intent(Intent.ACTION_SEND).apply { type = "text/csv"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            startActivity(Intent.createChooser(share, "Export inventory CSV"))
        } catch (e: Exception) { toast("Export failed: ${e.message}") }
    }
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
}

class SimpleWatcher(private val changed: () -> Unit) : TextWatcher {
    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { changed() }
    override fun afterTextChanged(s: Editable?) {}
}
