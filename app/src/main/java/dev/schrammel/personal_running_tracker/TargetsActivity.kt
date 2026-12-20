package dev.schrammel.personal_running_tracker
import dev.schrammel.personal_running_tracker.domain.units.fmtUs

import android.app.Application
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import dev.schrammel.personal_running_tracker.data.*
import dev.schrammel.personal_running_tracker.domain.stats.TargetTracker
import dev.schrammel.personal_running_tracker.settings.TrackingPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class TargetsActivity : AppCompatActivity() {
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
            val target = targets[position]
            AlertDialog.Builder(this).setMessage("Delete this target?")
                .setPositiveButton("Delete") { _, _ -> lifecycleScope.launch { db.targetDao().delete(target.id); reload() } }
                .setNegativeButton("Cancel", null).show()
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

    private fun editTarget(existing: TargetEntity?) {
        val view = layoutInflater.inflate(R.layout.dialog_target, null)
        val spinner = view.findViewById<Spinner>(R.id.kindSpinner)
        val value = view.findViewById<EditText>(R.id.valueEditText)
        val start = view.findViewById<EditText>(R.id.startEditText)
        val period = view.findViewById<Spinner>(R.id.periodSpinner)
        val durations = listOf(7L, 30L, 90L, 365L)
        period.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
            listOf("7 days", "30 days", "90 days", "1 year"))
        view.findViewById<View>(R.id.startLabel).visibility = View.GONE
        start.visibility = View.GONE
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, kinds)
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
        AlertDialog.Builder(this).setTitle(if (existing == null) "Create target" else "Edit target")
            .setView(view).setPositiveButton("Save") { _, _ ->
                val targetValue = value.text.toString().toDoubleOrNull()
                if (targetValue == null || targetValue <= 0) {
                    Toast.makeText(this, "Enter a positive value", Toast.LENGTH_SHORT).show(); return@setPositiveButton
                }
                val startAt = existing?.periodStartMs?.takeIf { it in 1..now } ?: now
                val endAt = startAt + durations[period.selectedItemPosition] * 86_400_000L
                val target = TargetEntity(id = existing?.id ?: 0L, kind = kinds[spinner.selectedItemPosition],
                    targetValue = targetValue, periodStartMs = startAt, periodEndMs = endAt, activityType = existing?.activityType)
                lifecycleScope.launch { withContext(Dispatchers.IO) { db.targetDao().upsert(target) }; reload() }
            }.setNegativeButton("Cancel", null).show()
    }

    private inner class TargetAdapter : android.widget.BaseAdapter() {
        override fun getCount() = targets.size
        override fun getItem(position: Int) = targets[position]
        override fun getItemId(position: Int) = targets[position].id
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = (convertView as? LinearLayout) ?: LinearLayout(this@TargetsActivity).apply {
                orientation = LinearLayout.VERTICAL; setPadding(24, 18, 24, 18)
                addView(TextView(context).also { it.id = android.R.id.text1; it.textSize = 16f })
                addView(ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).also { it.id = android.R.id.progress; it.max = 100 })
                addView(TextView(context).also { it.id = android.R.id.text2; it.textSize = 13f })
            }
            val item = targets[position]; val p = progress[item.id] ?: 0.0
            row.findViewById<TextView>(android.R.id.text1).text = "${item.kind}: ${fmtUs("%.1f", item.targetValue)}"
            row.findViewById<ProgressBar>(android.R.id.progress).progress = (p * 100).toInt()
            row.findViewById<TextView>(android.R.id.text2).text = "${(p * 100).toInt()}% complete • tap to edit, hold to delete"
            return row
        }
    }
}
