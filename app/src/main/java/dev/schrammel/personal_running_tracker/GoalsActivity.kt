package dev.schrammel.personal_running_tracker

import android.app.Application
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import dev.schrammel.personal_running_tracker.data.*
import dev.schrammel.personal_running_tracker.domain.stats.GoalEngine
import dev.schrammel.personal_running_tracker.domain.stats.TargetGoalPresentation
import dev.schrammel.personal_running_tracker.settings.TrackingPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class GoalsActivity : AppLockActivity() {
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
            confirmDeleteGoal(goals[pos])
            true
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

    private fun confirmDeleteGoal(goal: GoalEntity) {
        AlertDialog.Builder(this)
            .setTitle("Delete goal?")
            .setMessage("This removes the goal from this device.")
            .setPositiveButton("Delete") { _, _ ->
                lifecycleScope.launch {
                    try {
                        withContext(Dispatchers.IO) { db.goalDao().delete(goal.id) }
                        reload()
                    } catch (e: Exception) {
                        Toast.makeText(this@GoalsActivity, "Could not delete goal: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun editGoal(existing: GoalEntity?) {
        val view = layoutInflater.inflate(R.layout.dialog_goal, null)
        val kind = view.findViewById<Spinner>(R.id.kindSpinner)
        val period = view.findViewById<Spinner>(R.id.periodSpinner)
        val value = view.findViewById<EditText>(R.id.valueEditText)
        val valueLabel = view.findViewById<TextView>(R.id.goalValueLabel)
        kind.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, kinds)
        period.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, periods)
        kind.contentDescription = "Goal kind"
        period.contentDescription = "Period"
        value.contentDescription = "Goal value"
        view.findViewById<TextView>(R.id.goalKindLabel).labelFor = kind.id
        valueLabel.labelFor = value.id
        view.findViewById<TextView>(R.id.goalPeriodLabel).labelFor = period.id
        val prefs = TrackingPreferences(this)
        if (existing != null) {
            kind.setSelection(kinds.indexOf(existing.kind).coerceAtLeast(0))
            period.setSelection(periods.indexOf(existing.period).coerceAtLeast(0))
            value.setText(existing.targetValue.toString())
        } else {
            kind.setSelection(kinds.indexOf(prefs.defaultGoalKind).coerceAtLeast(0))
            value.setText(prefs.defaultGoalValue.toString())
        }
        fun updateValueLabel() {
            val label = TargetGoalPresentation.valueLabel(kinds[kind.selectedItemPosition])
            valueLabel.text = label
            value.hint = label
        }
        kind.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: android.widget.AdapterView<*>?, v: View?, pos: Int, id: Long) {
                updateValueLabel()
            }
            override fun onNothingSelected(p: android.widget.AdapterView<*>?) {}
        }
        updateValueLabel()

        val dialog = AlertDialog.Builder(this)
            .setTitle(if (existing == null) "Create goal" else "Edit goal")
            .setView(view)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val target = value.text.toString().toDoubleOrNull()
                if (target == null || target <= 0.0) {
                    value.error = "Enter a positive goal value"
                    return@setOnClickListener
                }
                value.error = null
                val selectedPeriod = periods[period.selectedItemPosition]
                val now = System.currentTimeMillis()
                val currentRace = existing?.takeIf { it.period == "RACE" && it.endMs > now }
                val raceEnd = if (selectedPeriod == "RACE") {
                    currentRace?.endMs ?: (now + 30L * 86_400_000L)
                } else existing?.endMs ?: now
                val startMs = if (selectedPeriod == "RACE" && currentRace == null) now
                else existing?.startMs ?: now
                val row = GoalEntity(id = existing?.id ?: 0L, kind = kinds[kind.selectedItemPosition],
                    period = selectedPeriod, targetValue = target, startMs = startMs, endMs = raceEnd)
                lifecycleScope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            if (existing == null) db.goalDao().insert(row) else db.goalDao().update(row)
                        }
                        reload()
                        dialog.dismiss()
                    } catch (e: Exception) {
                        Toast.makeText(this@GoalsActivity, "Could not save goal: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
        dialog.show()
    }

    private inner class GoalAdapter : android.widget.BaseAdapter() {
        override fun getCount() = goals.size
        override fun getItem(position: Int) = goals[position]
        override fun getItemId(position: Int) = goals[position].id
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView ?: layoutInflater.inflate(R.layout.item_goal, parent, false)
            val item = goals[position]
            val p = progress[item.id] ?: 0.0
            val percent = (p * 100).toInt()
            row.findViewById<TextView>(R.id.goalKind).text = TargetGoalPresentation.kindLabel(item.kind)
            row.findViewById<TextView>(R.id.goalValue).text =
                TargetGoalPresentation.formatValue(item.kind, item.targetValue)
            row.findViewById<TextView>(R.id.goalProgressPct).text = "$percent%"
            row.findViewById<TextView>(R.id.goalPeriod).text =
                item.period.lowercase().replaceFirstChar { it.uppercase() }
            row.findViewById<ProgressBar>(R.id.goalProgressBar).progress = percent
            row.findViewById<TextView>(R.id.goalStatus).text = "Tap to edit"
            row.findViewById<View>(R.id.goalDeleteButton).setOnClickListener {
                confirmDeleteGoal(item)
            }
            return row
        }
    }
}
