package dev.schrammel.personal_running_tracker
import dev.schrammel.personal_running_tracker.domain.units.fmtUs

import android.app.Application
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import dev.schrammel.personal_running_tracker.data.*
import dev.schrammel.personal_running_tracker.domain.stats.GoalEngine
import dev.schrammel.personal_running_tracker.settings.TrackingPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class GoalsActivity : AppCompatActivity() {
    private lateinit var db: AppDatabase
    private lateinit var adapter: GoalAdapter
    private val goals = mutableListOf<GoalEntity>()
    private val progress = mutableMapOf<Long, Double>()
    private val kinds = listOf("DISTANCE", "TIME", "PACE", "RACE")
    private val periods = listOf("WEEKLY", "MONTHLY", "YEARLY", "RACE")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_goals)
        db = AppDatabase.getInstance(applicationContext as Application)
        val list = findViewById<ListView>(R.id.goalsListView)
        findViewById<View>(R.id.backButton).setOnClickListener { finish() }
        list.emptyView = findViewById(R.id.goalsEmptyView)
        adapter = GoalAdapter(); list.adapter = adapter
        findViewById<View>(R.id.goalsFAB).setOnClickListener { editGoal(null) }
        list.setOnItemClickListener { _, _, pos, _ -> editGoal(goals[pos]) }
        list.setOnItemLongClickListener { _, _, pos, _ ->
            val goal = goals[pos]
            AlertDialog.Builder(this).setMessage("Delete this goal?")
                .setPositiveButton("Delete") { _, _ -> lifecycleScope.launch { withContext(Dispatchers.IO) { db.goalDao().delete(goal.id) }; reload() } }
                .setNegativeButton("Cancel", null).show(); true
        }
        reload()
    }

    private fun reload() = lifecycleScope.launch {
        val result = withContext(Dispatchers.IO) {
            val rows = db.goalDao().getAll(); val runs = db.runDao().getAllRuns().map { it.toRecord() }
            val now = System.currentTimeMillis()
            rows to rows.associate { it.id to GoalEngine(it).progress(runs, now).coerceIn(0.0, 1.0) }
        }
        goals.clear(); goals.addAll(result.first); progress.clear(); progress.putAll(result.second)
        adapter.notifyDataSetChanged()
    }

    private fun editGoal(existing: GoalEntity?) {
        val view = layoutInflater.inflate(R.layout.dialog_goal, null)
        val kind = view.findViewById<Spinner>(R.id.kindSpinner)
        val period = view.findViewById<Spinner>(R.id.periodSpinner)
        val value = view.findViewById<EditText>(R.id.valueEditText)
        kind.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, kinds)
        period.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, periods)
        val prefs = TrackingPreferences(this)
        if (existing != null) {
            kind.setSelection(kinds.indexOf(existing.kind).coerceAtLeast(0)); period.setSelection(periods.indexOf(existing.period).coerceAtLeast(0))
            value.setText(existing.targetValue.toString())
        } else {
            kind.setSelection(kinds.indexOf(prefs.defaultGoalKind).coerceAtLeast(0)); value.setText(prefs.defaultGoalValue.toString())
        }
        AlertDialog.Builder(this).setTitle(if (existing == null) "Create goal" else "Edit goal")
            .setView(view).setPositiveButton("Save") { _, _ ->
                val target = value.text.toString().toDoubleOrNull()
                if (target == null || target <= 0.0) { Toast.makeText(this, "Enter a positive goal value", Toast.LENGTH_SHORT).show(); return@setPositiveButton }
                val selectedPeriod = periods[period.selectedItemPosition]
                val now = System.currentTimeMillis()
                val raceEnd = if (selectedPeriod == "RACE") {
                    existing?.takeIf { it.period == "RACE" }?.endMs ?: (now + 30L * 86_400_000L)
                } else existing?.endMs ?: now
                val row = GoalEntity(id = existing?.id ?: 0L, kind = kinds[kind.selectedItemPosition], period = selectedPeriod,
                    targetValue = target, startMs = existing?.startMs ?: now,
                    endMs = raceEnd)
                lifecycleScope.launch { withContext(Dispatchers.IO) { if (existing == null) db.goalDao().insert(row) else db.goalDao().update(row) }; reload() }
            }.setNegativeButton("Cancel", null).show()
    }

    private inner class GoalAdapter : android.widget.BaseAdapter() {
        override fun getCount() = goals.size
        override fun getItem(position: Int) = goals[position]
        override fun getItemId(position: Int) = goals[position].id
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = (convertView as? LinearLayout) ?: LinearLayout(this@GoalsActivity).apply {
                orientation = LinearLayout.VERTICAL; setPadding(24, 18, 24, 18)
                addView(TextView(context).also { it.id = android.R.id.text1; it.textSize = 16f })
                addView(ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).also { it.id = android.R.id.progress; it.max = 100 })
                addView(TextView(context).also { it.id = android.R.id.text2; it.textSize = 13f })
            }
            val item = goals[position]; val p = progress[item.id] ?: 0.0
            row.findViewById<TextView>(android.R.id.text1).text = "${item.period.lowercase().replaceFirstChar { it.uppercase() }} ${item.kind}: ${fmtUs("%.1f", item.targetValue)}"
            row.findViewById<ProgressBar>(android.R.id.progress).progress = (p * 100).toInt()
            row.findViewById<TextView>(android.R.id.text2).text = "${(p * 100).toInt()}% to goal • tap to edit, hold to delete"
            return row
        }
    }
}
