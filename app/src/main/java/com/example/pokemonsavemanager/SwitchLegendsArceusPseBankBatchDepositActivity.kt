package com.example.pokemonsavemanager

import android.app.Activity
import android.app.AlertDialog
import android.net.Uri
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.security.MessageDigest
import java.util.concurrent.Executors

private data class LegendsArceusBatchDepositCandidate(
    val position: Int,
    val label: String,
    val record: ByteArray,
    val bankName: String
)

/** Copies a reviewed selection of exact native pasture PA8 records into content-addressed PSE Bank entries. */
class SwitchLegendsArceusPseBankBatchDepositActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private var sourceUri: Uri? = null
    private var expectedHash: String? = null
    private var pasture = 0
    private var candidates: List<LegendsArceusBatchDepositCandidate> = emptyList()
    private var busy = false
    private lateinit var status: TextView
    private lateinit var choose: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sourceUri = intent?.data
        expectedHash = intent?.getStringExtra("pse.switch.sha256")
        pasture = intent?.getIntExtra("pse.switch.pokemon.pasture", 0) ?: 0
        if (sourceUri == null || expectedHash.isNullOrBlank() || pasture !in 1..32) {
            finish()
            return
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad * 2, pad, pad)
        }
        root.addView(TextView(this).apply { text = "Legends: Arceus • PSE Bank"; textSize = 24f })
        root.addView(TextView(this).apply { text = "Copy selected native PA8 from Pasture $pasture"; textSize = 20f })
        root.addView(TextView(this).apply {
            text = "Choose several readable native Pokémon from this pasture. PSE reopens the exact save before copying, verifies every complete 360-byte stored PA8, and stores each content-addressed entry byte-for-byte. The Legends: Arceus save, every pasture slot, party data and native container integrity remain unchanged."
            textSize = 16f
        })
        status = TextView(this).apply { text = "Reopening and validating Pasture $pasture from the selected save…"; textSize = 16f }
        root.addView(status)
        choose = Button(this).apply {
            text = "Choose Pokémon"
            isEnabled = false
            setOnClickListener { showSelection() }
        }
        root.addView(choose)
        root.addView(Button(this).apply { text = "Back"; setOnClickListener { if (!busy) finish() } })
        setContentView(ScrollView(this).apply { addView(root) })
        loadCandidates()
    }

    private fun loadCandidates() {
        setBusy(true)
        worker.execute {
            val result = runCatching { candidatesFrom(readVerifiedSource()) }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                result.onSuccess {
                    candidates = it
                    choose.text = if (it.isEmpty()) "Choose Pokémon" else "Choose from ${it.size} Pokémon"
                    status.text = if (it.isEmpty())
                        "Pasture $pasture has no readable native Pokémon available to copy. Empty and unreadable slots remain untouched."
                    else "${it.size} readable native Pokémon available in Pasture $pasture. Empty and unreadable slots are excluded."
                }.onFailure {
                    status.text = it.message ?: "The selected Legends: Arceus save could not be validated."
                }
                setBusy(false)
            }
        }
    }

    private fun showSelection() {
        if (busy || candidates.isEmpty()) return
        val selected = BooleanArray(candidates.size)
        var bulkButton: Button? = null
        var reviewButton: Button? = null
        fun refreshSelectionActions() {
            bulkButton?.text = if (selected.all { it }) "Clear all" else "Select all"
            reviewButton?.text = "Review (${selected.count { it }})"
            reviewButton?.isEnabled = selected.any { it }
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Pasture $pasture • Choose 1-${candidates.size} native PA8 records")
            .setMultiChoiceItems(candidates.map { it.label }.toTypedArray(), selected) { _, index, checked ->
                selected[index] = checked
                refreshSelectionActions()
            }
            .setNegativeButton("Cancel") { _, _ ->
                val count = selected.count { it }
                status.text = "Cancelled Bank selection from Pasture $pasture with $count record${if (count == 1) "" else "s"} selected. Nothing was copied."
            }
            .setNeutralButton("Select all", null)
            .setPositiveButton("Review (0)", null)
            .create()
        dialog.setOnCancelListener {
            val count = selected.count { it }
            status.text = "Cancelled Bank selection from Pasture $pasture with $count record${if (count == 1) "" else "s"} selected. Nothing was copied."
        }
        dialog.setOnShowListener {
            bulkButton = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
            reviewButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            refreshSelectionActions()
            bulkButton?.setOnClickListener {
                val check = selected.any { !it }
                selected.indices.forEach { index ->
                    selected[index] = check
                    dialog.listView.setItemChecked(index, check)
                }
                refreshSelectionActions()
            }
            reviewButton?.setOnClickListener {
                val chosen = candidates.filterIndexed { index, _ -> selected[index] }
                if (chosen.isEmpty()) {
                    status.text = "Choose at least one Pokémon. Nothing was copied."
                } else {
                    dialog.dismiss()
                    review(chosen)
                }
            }
        }
        dialog.show()
    }

    private fun review(chosen: List<LegendsArceusBatchDepositCandidate>) {
        if (busy) return
        setBusy(true)
        worker.execute {
            val result = runCatching {
                val current = candidatesFrom(readVerifiedSource())
                val exact = chosen.map { reviewed ->
                    current.firstOrNull { it.position == reviewed.position && it.record.contentEquals(reviewed.record) }
                        ?: error("Pasture $pasture, slot ${reviewed.position} changed during review.")
                }
                val bankDirectory = java.io.File(filesDir, "pse_bank").canonicalFile
                val existingBankNames = exact.distinctBy { it.bankName }.mapNotNull { candidate ->
                    val target = java.io.File(bankDirectory, candidate.bankName).canonicalFile
                    require(target.parentFile == bankDirectory) { "The PSE Bank destination is unavailable." }
                    if (!target.exists()) null
                    else {
                        require(target.isFile && target.readBytes().contentEquals(candidate.record)) {
                            "A Legends: Arceus Bank entry no longer matches its content hash."
                        }
                        candidate.bankName
                    }
                }.toSet()
                exact to existingBankNames
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                setBusy(false)
                result.onSuccess { (exact, existingBankNames) ->
                    showFinalReview(exact, existingBankNames)
                }.onFailure { status.text = it.message ?: "The selected batch changed during review." }
            }
        }
    }

    private fun showFinalReview(
        chosen: List<LegendsArceusBatchDepositCandidate>,
        existingBankNames: Set<String>
    ) {
        val sourceHash = requireNotNull(expectedHash)
        val uniqueCount = chosen.map { it.bankName }.distinct().size
        val existingEntryCount = existingBankNames.size
        val newEntryCount = uniqueCount - existingEntryCount
        val duplicatePayloadCount = chosen.size - uniqueCount
        val uniquePayloadBytes = chosen.distinctBy { it.bankName }.sumOf { it.record.size }
        val totalPayloadBytes = chosen.sumOf { it.record.size }
        val repeatedPayloadBytes = totalPayloadBytes - uniquePayloadBytes
        val orderedPayloadHash = MessageDigest.getInstance("SHA-256").run {
            chosen.forEach { update(it.record) }
            digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        }
        val message = buildString {
            append("Copy ${chosen.size} selected native PA8 record${if (chosen.size == 1) "" else "s"} from Pasture $pasture to PSE Bank?\n\n")
            append("Source native format: Legends: Arceus PA8 (${chosen.size} exact records)\n")
            append("Destination Bank format: Legends: Arceus PA8\n")
            append("Exact selected native payload: $totalPayloadBytes bytes\n")
            append("Ordered selected payload SHA-256: $orderedPayloadHash\n")
            append("Duplicate selected payloads sharing Bank entries: $duplicatePayloadCount\n")
            append("Existing matching Bank entries at review: $existingEntryCount\n")
            append("New Bank entries required at review: $newEntryCount\n")
            append("Unique selected payload represented by Bank entries: $uniquePayloadBytes bytes\n")
            append("Repeated selected payload represented by shared Bank entries: $repeatedPayloadBytes bytes\n\n")
            append("Source save SHA-256: $sourceHash\n\n")
            chosen.forEach {
                val payloadOffset = ((pasture - 1) * 30 + it.position - 1) * LegendsArceusPokemonReadOnly.STORED_SIZE
                val payloadEnd = payloadOffset + it.record.size - 1
                append("• Slot ${it.position}: ${it.label.substringAfter(": ")}\n  ${it.bankName}\n")
                append("  Record SHA-256: ${sha256(it.record)}\n")
                append("  Bank entry at review: ${if (it.bankName in existingBankNames) "existing verified" else "new required"}\n")
                append("  Native pasture payload range: 0x${payloadOffset.toString(16).uppercase()}-0x${payloadEnd.toString(16).uppercase()}\n")
            }
            append("\n$uniqueCount content-addressed Bank entr${if (uniqueCount == 1) "y" else "ies"} will exist after verification. Identical PA8 bytes share one Bank entry. The source save, pasture slots, party data, records, checksums and title identity remain unchanged.")
        }
        val dialog = AlertDialog.Builder(this).setTitle("Review Pasture $pasture Bank batch")
            .setMessage(message)
            .setNegativeButton("Cancel") { _, _ ->
                status.text = "Cancelled copying ${chosen.size} reviewed Bank record${if (chosen.size == 1) "" else "s"} from Pasture $pasture. Nothing was copied."
            }
            .setPositiveButton("Copy ${chosen.size} to PSE Bank") { _, _ -> commit(chosen) }
            .create()
        dialog.setOnCancelListener {
            status.text = "Cancelled copying ${chosen.size} reviewed Bank record${if (chosen.size == 1) "" else "s"} from Pasture $pasture. Nothing was copied."
        }
        dialog.show()
    }

    private fun commit(chosen: List<LegendsArceusBatchDepositCandidate>) {
        if (busy) return
        setBusy(true)
        status.text = "Reopening Pasture $pasture and verifying ${chosen.size} reviewed Bank record${if (chosen.size == 1) "" else "s"}…"
        worker.execute {
            val result = runCatching {
                val current = candidatesFrom(readVerifiedSource())
                val exact = chosen.map { reviewed ->
                    current.firstOrNull { it.position == reviewed.position && it.record.contentEquals(reviewed.record) }
                        ?: error("Pasture $pasture, slot ${reviewed.position} changed before copying.")
                }
                SwitchPseBankStore.depositLegendsArceusBatch(this, exact.map { it.record })
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                status.text = result.fold(
                    onSuccess = {
                        val unique = it.entries.map { file -> file.name }.distinct()
                        "Native Legends: Arceus Bank batch from Pasture $pasture verified.\nReviewed ${chosen.size} native record${if (chosen.size == 1) "" else "s"}; ${unique.size} content-addressed entr${if (unique.size == 1) "y" else "ies"} available; ${it.createdEntries.size} newly created.\n\n" +
                            unique.joinToString("\n") + "\n\nThe source save and every native pasture slot remain unchanged."
                    },
                    onFailure = { (it.message ?: "The native Bank batch could not be copied.") + "\n\nThe Legends: Arceus save was not changed." }
                )
                if (result.isSuccess) candidates = emptyList()
                setBusy(false)
            }
        }
    }

    private fun readVerifiedSource(): ByteArray {
        val uri = sourceUri ?: error("Reopen the selected Legends: Arceus save from PSE.")
        require(uri.scheme == "content") { "A document source is required." }
        val bytes = LegendsArceusPseBankRestoreEditing.readSaveBytes(
            contentResolver.openInputStream(uri) ?: error("The source document cannot be read.")
        )
        require(sha256(bytes) == expectedHash) { "The selected save changed. Reopen it from PSE." }
        return bytes
    }

    private fun candidatesFrom(source: ByteArray): List<LegendsArceusBatchDepositCandidate> {
        val storage = LegendsArceusStorageReadOnly.read(source)
        val block = LegendsArceusSaveValidation.readPokemonBlocks(source).pastures
        val size = LegendsArceusPokemonReadOnly.STORED_SIZE
        return storage.pasture(pasture - 1).mapNotNull { slot ->
            val pokemon = (slot.read as? LegendsArceusSlotRead.Pokemon)?.value ?: return@mapNotNull null
            val offset = ((pasture - 1) * 30 + slot.position - 1) * size
            val record = block.copyOfRange(offset, offset + size)
            require(LegendsArceusPokemonReadOnly.read(record) is LegendsArceusSlotRead.Pokemon) {
                "Pasture $pasture, slot ${slot.position} no longer contains a checksum-valid native PA8."
            }
            val species = LegendsArceusSpeciesNames.name(pokemon.species)
            val name = pokemon.nickname.takeIf { it.isNotBlank() && it != species }
                ?.let { "$it ($species)" } ?: species
            LegendsArceusBatchDepositCandidate(
                slot.position,
                "Slot ${slot.position}: $name" +
                    (if (pokemon.shiny) " • Shiny" else "") +
                    (if (pokemon.isAlpha) " • Alpha" else "") +
                    (if (pokemon.isNoble) " • Noble" else "") +
                    (if (pokemon.isEgg) " • Egg" else ""),
                record,
                "switch_pla_${sha256(record)}.pa8"
            )
        }
    }

    private fun setBusy(value: Boolean) {
        busy = value
        choose.isEnabled = !value && candidates.isNotEmpty()
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }

    @Deprecated("Legacy Activity back callback")
    override fun onBackPressed() { if (!busy) super.onBackPressed() }
    override fun onDestroy() { worker.shutdown(); super.onDestroy() }
}
