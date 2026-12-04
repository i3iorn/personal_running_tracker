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
import dev.schrammel.personal_running_tracker.data.TargetDao
import dev.schrammel.personal_running_tracker.data.TargetEntity
import kotlinx.coroutines.launch

class TargetsActivity : AppCompatActivity() {

    private lateinit var targetsListView: ListView
    private lateinit var targetsFAB: FloatingActionButton
    private lateinit var targetsAdapter: ArrayAdapter<TargetEntity>
    private lateinit var db: TargetDao

    private val targetList = mutableListOf<TargetEntity>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_targets)

        targetsListView = findViewById(R.id.targetsListView)
        targetsFAB = findViewById(R.id.targetsFAB)

        db = AppDatabase.getInstance(applicationContext as android.app.Application).targetDao()

        targetsAdapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, targetList)
        targetsListView.adapter = targetsAdapter

        targetsFAB.setOnClickListener {
            showCreateTargetDialog()
        }

        loadTargets()
    }

    private fun loadTargets() {
        lifecycleScope.launch {
            val targets = db.getAll()
            targetList.clear()
            targetList.addAll(targets)
            targetsAdapter.notifyDataSetChanged()
        }
    }

    private fun showCreateTargetDialog() {
        val inflater = layoutInflater
        val dialogView = inflater.inflate(R.layout.dialog_target, null)

        val kindSpinner = dialogView.findViewById<android.widget.Spinner>(R.id.kindSpinner)
        val valueEditText = dialogView.findViewById<android.widget.EditText>(R.id.valueEditText)
        val startEditText = dialogView.findViewById<android.widget.EditText>(R.id.startEditText)
        val endEditText = dialogView.findViewById<android.widget.EditText>(R.id.endEditText)

        val kinds = listOf("DISTANCE", "PACE", "DURATION", "RACE")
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
                    "DISTANCE" -> 5000.0
                    "PACE" -> 6.0
                    "DURATION" -> 1800.0
                    "RACE" -> 50000.0
                    else -> 0.0
                }
                valueEditText.setText(targetValue.toString())
            }

            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }

        AlertDialog.Builder(this)
            .setTitle("Create Target")
            .setView(dialogView)
            .setPositiveButton("Create") { _, _ ->
                val valueText = valueEditText.text.toString()
                val value = valueText.toDoubleOrNull() ?: 0.0
                val startMs = startEditText.text.toString().toLongOrNull() ?: 0L
                val endMs = endEditText.text.toString().toLongOrNull() ?: 0L

                val target = TargetEntity(
                    kind = kinds[kindSpinner.selectedItemPosition],
                    targetValue = value,
                    periodStartMs = startMs,
                    periodEndMs = endMs,
                    activityType = null
                )

                lifecycleScope.launch {
                    db.insert(target)
                    loadTargets()
                    Toast.makeText(this@TargetsActivity, "Target created", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun onNewTargetCreated() {
        loadTargets()
    }
}