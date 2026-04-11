package com.syncplay.ui.settings

import android.content.Context
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import com.syncplay.databinding.ActivityListEditorBinding

class ListEditorActivity : AppCompatActivity() {

    private lateinit var binding: ActivityListEditorBinding
    private lateinit var adapter: ChoiceEditorAdapter
    private val choices = mutableListOf<String>()

    private lateinit var prefKey: String
    private var isEmojiMode: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityListEditorBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val title = intent.getStringExtra("EXTRA_TITLE") ?: "Editor"
        prefKey = intent.getStringExtra("EXTRA_PREF_KEY") ?: ""
        isEmojiMode = intent.getBooleanExtra("EXTRA_IS_EMOJI", false)

        binding.editorTitle.text = title
        if (isEmojiMode) {
            binding.addChoiceInput.hint = "Enter emojis..."
        }

        setupRecyclerView()
        loadData()
        setupListeners()
    }

    private fun setupRecyclerView() {
        adapter = ChoiceEditorAdapter { position ->
            choices.removeAt(position)
            saveData()
            adapter.submitList(choices.toList())
        }
        binding.choicesRecyclerView.layoutManager = LinearLayoutManager(this)
        binding.choicesRecyclerView.adapter = adapter
    }

    private fun loadData() {
        val prefs = getSharedPreferences("SyncPlayPrefs", Context.MODE_PRIVATE)
        val raw = prefs.getString(prefKey, "") ?: ""
        
        choices.clear()
        if (isEmojiMode) {
            var offset = 0
            while (offset < raw.length) {
                val codePoint = raw.codePointAt(offset)
                choices.add(String(Character.toChars(codePoint)))
                offset += Character.charCount(codePoint)
            }
        } else {
            choices.addAll(raw.split(",").map { it.trim() }.filter { it.isNotBlank() })
        }
        adapter.submitList(choices.toList())
    }

    private fun setupListeners() {
        binding.btnBack.setOnClickListener { finish() }

        binding.btnAddChoice.setOnClickListener {
            val input = binding.addChoiceInput.text.toString().trim()
            if (input.isBlank()) return@setOnClickListener

            if (isEmojiMode) {
                // Correctly extract emojis from input
                var offset = 0
                while (offset < input.length) {
                    val codePoint = input.codePointAt(offset)
                    val emoji = String(Character.toChars(codePoint))
                    if (choices.size < 20) {
                        choices.add(emoji)
                    }
                    offset += Character.charCount(codePoint)
                }
            } else {
                if (choices.size < 10) {
                    choices.add(input)
                } else {
                    Toast.makeText(this, "Maximum 10 comments allowed", Toast.LENGTH_SHORT).show()
                }
            }

            saveData()
            adapter.submitList(choices.toList())
            binding.addChoiceInput.text?.clear()
        }
    }

    private fun saveData() {
        val prefs = getSharedPreferences("SyncPlayPrefs", Context.MODE_PRIVATE)
        val result = if (isEmojiMode) {
            choices.joinToString("")
        } else {
            choices.joinToString(",")
        }
        prefs.edit().putString(prefKey, result).apply()
    }
}
