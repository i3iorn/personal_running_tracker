package dev.schrammel.personal_running_tracker

import android.app.Application
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import dev.schrammel.personal_running_tracker.data.*
import dev.schrammel.personal_running_tracker.domain.stats.TargetGoalPresentation
import dev.schrammel.personal_running_tracker.domain.stats.TargetTracker
import dev.schrammel.personal_running_tracker.settings.TrackingPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class TargetsActivity : AppLockActivity() {
    private lateinit var list: ListView
    private lateinit var db: AppDatabase
    private lateinit var adapter: TargetAdapter
    private val targets = mutableListOf<TargetEntity>()
    private val progress = mutableMapOf<Long, Double>()
    private val kinds = listOf("DISTANCE", "PACE", "DURATION", "RACE")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_targets)
        list = findViewById(R.id.targetsListView)
        findViewById<View>(R.id.backButton).setOnClickListener { finish() }
        list.emptyView = findViewById(R.id.targetsEmptyView)
        db = AppDatabase.getInstance(applicationContext as Application)
        adapter = TargetAdapter()
        list.adapter = adapter
        findViewById<View>(R.id.targetsFAB).setOnClickListener { editTarget(null) }
        list.setOnItemClickListener { _, _, position, _ -> editTarget(targets[position]) }
        list.setOnItemLongClickListener { _, _, position, _ ->
            confirmDeleteTarget(targets[position])
            true
        }
        reload()
    }

    private fun reload() = lifecycleScope.launch {
        val result = withContext(Dispatchers.IO) {
            val rows = db.targetDao().getAll()
            val runs = db.runDao().getAllRuns().map { it.toRecord() }
            val now = System.currentTimeMillis()
            rows to rows.associate { it.id to TargetTracker(it).progress(runs, now).coerceIn(0.0, 1.0) }
        }
        targets.clear(); targets.addAll(result.first)
        progress.clear(); progress.putAll(result.second)
        adapter.notifyDataSetChanged()
    }

    private fun confirmDeleteTarget(target: TargetEntity) {
        AlertDialog.Builder(this)
            .setTitle("Delete target?")
            .setMessage("This removes the target from this device.")
            .setPositiveButton("Delete") { _, _ ->
                lifecycleScope.launch {
                    try {
                        withContext(Dispatchers.IO) { db.targetDao().delete(target.id) }
                        reload()
                    } catch (e: Exception) {
                        Toast.makeText(this@TargetsActivity, "Could not delete target: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun editTarget(existing: TargetEntity?) {
        val view = layoutInflater.inflate(R.layout.dialog_target, null)
        val spinner = view.findViewById<Spinner>(R.id.kindSpinner)
        val value = view.findViewById<EditText>(R.id.valueEditText)
        val valueLabel = view.findViewById<TextView>(R.id.valueLabel)
        val start = view.findViewById<EditText>(R.id.startEditText)
        val period = view.findViewById<Spinner>(R.id.periodSpinner)
        val durations = listOf(7L, 30L, 90L, 365L)
        period.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
            listOf("7 days", "30 days", "90 days", "1 year"))
        // The period spinner needs its label; the unused start-offset field does not.
        view.findViewById<View>(R.id.endLabel).visibility = View.GONE
        start.visibility = View.GONE
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, kinds)
        spinner.contentDescription = "Target kind"
        period.contentDescription = "Period"
        value.contentDescription = "Target value"
        view.findViewById<TextView>(R.id.targetLabel).labelFor = spinner.id
        valueLabel.labelFor = value.id
        view.findViewById<TextView>(R.id.startLabel).labelFor = period.id
        val prefs = TrackingPreferences(this)
        val now = System.currentTimeMillis()
        if (existing != null) {
            spinner.setSelection(kinds.indexOf(existing.kind).coerceAtLeast(0))
            value.setText(existing.targetValue.toString())
            val days = ((existing.periodEndMs - existing.periodStartMs) / 86_400_000L).coerceAtLeast(1L)
            period.setSelection(durations.indices.minBy { kotlin.math.abs(durations[it] - days) })
        } else {
            spinner.setSelection(kinds.indexOf(prefs.defaultTargetKind).coerceAtLeast(0))
            value.setText(prefs.defaultTargetValue.toString())
            period.setSelection(1)
        }
        fun updateValueLabel() {
            val label = TargetGoalPresentation.valueLabel(kinds[spinner.selectedItemPosition])
            valueLabel.text = label
            value.hint = label
        }
        spinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: android.widget.AdapterView<*>?, v: View?, pos: Int, id: Long) {
                updateValueLabel()
            }
            override fun onNothingSelected(p: android.widget.AdapterView<*>?) {}
        }
        updateValueLabel()

        val dialog = AlertDialog.Builder(this)
            .setTitle(if (existing == null) "Create target" else "Edit target")
            .setView(view)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val targetValue = value.text.toString().toDoubleOrNull()
                if (targetValue == null || targetValue <= 0) {
                    value.error = "Enter a positive value"
                    return@setOnClickListener
                }
                value.error = null
                val startAt = existing?.let { current ->
                    current.periodStartMs.takeIf { it in 1..now && current.periodEndMs > now }
                } ?: now
                val endAt = startAt + durations[period.selectedItemPosition] * 86_400_000L
                val target = TargetEntity(id = existing?.id ?: 0L, kind = kinds[spinner.selectedItemPosition],
                    targetValue = targetValue, periodStartMs = startAt, periodEndMs = endAt,
                    activityType = existing?.activityType)
                lifecycleScope.launch {
                    try {
                        withContext(Dispatchers.IO) { db.targetDao().upsert(target) }
                        reload()
                        dialog.dismiss()
                    } catch (e: Exception) {
                        Toast.makeText(this@TargetsActivity, "Could not save target: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
        dialog.show()
    }

    private inner class TargetAdapter : android.widget.BaseAdapter() {
        override fun getCount() = targets.size
        override fun getItem(position: Int) = targets[position]
        override fun getItemId(position: Int) = targets[position].id
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView ?: layoutInflater.inflate(R.layout.item_target, parent, false)
            val item = targets[position]
            val p = progress[item.id] ?: 0.0
            val percent = (p * 100).toInt()
            row.findViewById<TextView>(R.id.targetKind).text = TargetGoalPresentation.kindLabel(item.kind)
            row.findViewById<TextView>(R.id.targetValue).text =
                TargetGoalPresentation.formatValue(item.kind, item.targetValue)
            row.findViewById<TextView>(R.id.targetProgressPct).text = "$percent%"
            val days = ((item.periodEndMs - item.periodStartMs) / 86_400_000L).coerceAtLeast(1L)
            row.findViewById<TextView>(R.id.targetPeriod).text =
                if (item.kind == "RACE") "Race target" else "$days-day period"
            row.findViewById<ProgressBar>(R.id.targetProgressBar).progress = percent
            row.findViewById<TextView>(R.id.targetStatus).text = "Tap to edit"
            row.findViewById<View>(R.id.targetDeleteButton).setOnClickListener {
                confirmDeleteTarget(item)
            }
            return row
        }
    }
}
