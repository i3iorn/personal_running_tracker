package dev.schrammel.personal_running_tracker

import android.app.Application
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import dev.schrammel.personal_running_tracker.data.AppDatabase
import dev.schrammel.personal_running_tracker.data.SafetyContactEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SafetyContactsActivity : AppCompatActivity() {
    private lateinit var db: AppDatabase
    private lateinit var adapter: ContactAdapter
    private val contacts = mutableListOf<SafetyContactEntity>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = AppDatabase.getInstance(applicationContext as Application)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setPadding(16, 16, 16, 16)
        }
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            addView(com.google.android.material.button.MaterialButton(this@SafetyContactsActivity).apply {
                text = "Back"
                contentDescription = "Back"
                minWidth = 0
                setOnClickListener { finish() }
            })
        })
        root.addView(TextView(this).apply {
            text = "Safety contacts"
            textSize = 22f
        })
        root.addView(TextView(this).apply {
            text = "Contacts are stored on this device. Sharing opens your messaging app for you to review and send."
            textSize = 14f
            setPadding(0, 8, 0, 12)
        })
        val list = ListView(this)
        adapter = ContactAdapter()
        list.adapter = adapter
        root.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val addButton = com.google.android.material.button.MaterialButton(this).apply {
            text = "Add safety contact"
            setOnClickListener { showContactEditor(null) }
        }
        root.addView(addButton)
        setContentView(root)
        list.setOnItemClickListener { _, _, position, _ -> showContactEditor(contacts[position]) }
        list.setOnItemLongClickListener { _, _, position, _ ->
            val contact = contacts[position]
            AlertDialog.Builder(this).setMessage("Delete ${contact.name}?")
                .setPositiveButton("Delete") { _, _ ->
                    lifecycleScope.launch { withContext(Dispatchers.IO) { db.safetyContactDao().delete(contact.id) }; reload() }
                }.setNegativeButton("Cancel", null).show()
            true
        }
        reload()
    }

    private fun reload() = lifecycleScope.launch {
        val result = withContext(Dispatchers.IO) { db.safetyContactDao().getAll() }
        contacts.clear(); contacts.addAll(result); adapter.notifyDataSetChanged()
    }

    private fun showContactEditor(existing: SafetyContactEntity?) {
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 8, 24, 0) }
        fun field(hintText: String, inputType: Int, initial: String): EditText = EditText(this).apply {
            hint = hintText; this.inputType = inputType; setText(initial)
        }.also { form.addView(it) }
        val name = field("Name", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS, existing?.name.orEmpty())
        val phone = field("Phone number (optional)", InputType.TYPE_CLASS_PHONE, existing?.phone.orEmpty())
        val email = field("Email address (optional)", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, existing?.email.orEmpty())
        val dialog = AlertDialog.Builder(this).setTitle(if (existing == null) "Add safety contact" else "Edit safety contact")
            .setView(form).setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val cleanName = name.text.toString().trim()
                val cleanPhone = phone.text.toString().trim()
                val cleanEmail = email.text.toString().trim()
                if (cleanName.isBlank() || (cleanPhone.isBlank() && cleanEmail.isBlank())) {
                    Toast.makeText(this, "Enter a name and a phone number or email", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val contact = SafetyContactEntity(existing?.id ?: 0L, cleanName, cleanPhone, cleanEmail)
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        if (existing == null) db.safetyContactDao().insert(contact) else db.safetyContactDao().update(contact)
                    }
                    reload()
                }
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private inner class ContactAdapter : android.widget.BaseAdapter() {
        override fun getCount() = contacts.size
        override fun getItem(position: Int) = contacts[position]
        override fun getItemId(position: Int) = contacts[position].id
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val text = (convertView as? TextView) ?: TextView(this@SafetyContactsActivity).apply {
                textSize = 16f; setPadding(12, 16, 12, 16)
            }
            val contact = contacts[position]
            text.text = listOf(contact.name, contact.phone, contact.email).filter { it.isNotBlank() }.joinToString("\n")
            return text
        }
    }
}
