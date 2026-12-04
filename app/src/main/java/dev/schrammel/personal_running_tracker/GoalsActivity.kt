package dev.schrammel.personal_running_tracker

import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.ListView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.floatingactionbutton.FloatingActionButton
import dev.schrammel.personal_running_tracker.data.AppDatabase
import dev.schrammel.personal_running_tracker.data.GoalDao
import dev.schrammel.personal_running_tracker.data.GoalEntity
import kotlinx.coroutines.launch

class GoalsActivity : AppCompatActivity() {

    private lateinit var goalsListView: ListView
    private lateinit var goalsFAB: FloatingActionButton
    private lateinit var goalsAdapter: ArrayAdapter<GoalEntity>
    private lateinit var db: GoalDao

    private val goalList = mutableListOf<GoalEntity>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_goals)

        goalsListView = findViewById(R.id.goalsListView)
        goalsFAB = findViewById(R.id.goalsFAB)

        db = AppDatabase.getInstance(applicationContext as android.app.Application).goalDao()

        goalsAdapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, goalList)
        goalsListView.adapter = goalsAdapter

        goalsFAB.setOnClickListener {
            showCreateGoalDialog()
        }

        loadGoals()
    }

    private fun loadGoals() {
        lifecycleScope.launch {
            val goals = db.getAll()
            goalList.clear()
            goalList.addAll(goals)
            goalsAdapter.notifyDataSetChanged()
        }
    }

    private fun showCreateGoalDialog() {
        val inflater = layoutInflater
        val dialogView = inflater.inflate(R.layout.dialog_goal, null)

        val kindSpinner = dialogView.findViewById<android.widget.Spinner>(R.id.kindSpinner)
        val valueEditText = dialogView.findViewById<android.widget.EditText>(R.id.valueEditText)
        val periodSpinner = dialogView.findViewById<android.widget.Spinner>(R.id.periodSpinner)

        val kinds = listOf("DISTANCE", "TIME", "PACE", "RACE")
        kindSpinner.adapter = android.widget.ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item, kinds)

        kindSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: android.widget.AdapterView<*>,
                view: android.view.View?,
                position: Int,
                id: Long
            ) {
                val targetValue = when (kinds[position]) {
                    "DISTANCE" -> 10000.0
                    "TIME" -> 3600.0
                    "PACE" -> 6.0
                    "RACE" -> 50000.0
                    else -> 0.0
                }
                valueEditText.setText(targetValue.toString())
            }

            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }

        val periods = listOf("WEEKLY", "MONTHLY", "YEARLY", "RACE")
        periodSpinner.adapter = android.widget.ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item, periods)

        AlertDialog.Builder(this)
            .setTitle("Create Goal")
            .setView(dialogView)
            .setPositiveButton("Create") { _, _ ->
                val valueText = valueEditText.text.toString()
                val value = valueText.toDoubleOrNull() ?: 0.0
                val period = periods[periodSpinner.selectedItemPosition]

                val goal = GoalEntity(
                    kind = kinds[kindSpinner.selectedItemPosition],
                    targetValue = value,
                    period = period,
                    startMs = System.currentTimeMillis(),
                    endMs = System.currentTimeMillis()
                )

                lifecycleScope.launch {
                    db.insert(goal)
                    loadGoals()
                    Toast.makeText(this@GoalsActivity, "Goal created", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun onNewGoalCreated() {
        loadGoals()
    }
}