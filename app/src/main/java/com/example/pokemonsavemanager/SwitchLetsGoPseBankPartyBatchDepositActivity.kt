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

private data class LetsGoPartyBatchDepositCandidate(
    val position: Int,
    val index: Int,
    val label: String,
    val record: ByteArray,
    val bankName: String
)

/** Copies a reviewed selection of exact native PB7 Party records into content-addressed PSE Bank entries. */
class SwitchLetsGoPseBankPartyBatchDepositActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private var sourceUri: Uri? = null
    private var expectedHash: String? = null
    private var candidates: List<LetsGoPartyBatchDepositCandidate> = emptyList()
    private var busy = false
    private lateinit var status: TextView
    private lateinit var choose: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sourceUri = intent?.data
        expectedHash = intent?.getStringExtra("pse.switch.sha256")
        if (sourceUri == null || expectedHash.isNullOrBlank()) {
            finish()
            return
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad * 2, pad, pad)
        }
        root.addView(TextView(this).apply { text = "Let's Go • PSE Bank"; textSize = 24f })
        root.addView(TextView(this).apply { text = "Copy selected native Party PB7"; textSize = 20f })
        root.addView(TextView(this).apply {
            text = "Choose several readable native Pokémon from the current Party. PSE reopens the exact save before copying, follows each reviewed native Party pointer to its exact 260-byte PB7 in the shared stored list, and stores each content-addressed entry byte-for-byte. Party order, Party pointers, partner pointer, stored-list order and the Let's Go save remain unchanged."
            textSize = 16f
        })
        status = TextView(this).apply { text = "Reopening and validating the selected save…"; textSize = 16f }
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
                        "The current Party has no readable native Pokémon available to copy. Empty and unreadable Party pointers remain untouched."
                    else "${it.size} readable native Pokémon available in the current Party. Empty and unreadable Party pointers are excluded."
                }.onFailure {
                    status.text = it.message ?: "The selected Let's Go save could not be validated."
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
            .setTitle("Choose 1-${candidates.size} native Party PB7 records")
            .setMultiChoiceItems(candidates.map { it.label }.toTypedArray(), selected) { _, index, checked ->
                selected[index] = checked
                refreshSelectionActions()
            }
            .setNegativeButton("Cancel") { _, _ ->
                val count = selected.count { it }
                status.text = "Cancelled Party Bank selection with $count record${if (count == 1) "" else "s"} selected. Nothing was copied."
            }
            .setNeutralButton("Select all", null)
            .setPositiveButton("Review (0)", null)
            .create()
        dialog.setOnCancelListener {
            val count = selected.count { it }
            status.text = "Cancelled Party Bank selection with $count record${if (count == 1) "" else "s"} selected. Nothing was copied."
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

    private fun review(chosen: List<LetsGoPartyBatchDepositCandidate>) {
        if (busy) return
        setBusy(true)
        worker.execute {
            val result = runCatching {
                val current = candidatesFrom(readVerifiedSource())
                val exact = chosen.map { reviewed ->
                    current.firstOrNull {
                        it.position == reviewed.position && it.index == reviewed.index &&
                            it.record.contentEquals(reviewed.record)
                    } ?: error("Party slot ${reviewed.position} changed during review.")
                }
                val bankDirectory = java.io.File(filesDir, "pse_bank").canonicalFile
                val existingBankNames = exact.distinctBy { it.bankName }.mapNotNull { candidate ->
                    val target = java.io.File(bankDirectory, candidate.bankName).canonicalFile
                    require(target.parentFile == bankDirectory) { "The PSE Bank destination is unavailable." }
                    if (!target.exists()) null
                    else {
                        require(target.isFile && target.readBytes().contentEquals(candidate.record)) {
                            "A Let's Go Bank entry no longer matches its content hash."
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
        chosen: List<LetsGoPartyBatchDepositCandidate>,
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
            append("Copy ${chosen.size} selected native Party PB7 record${if (chosen.size == 1) "" else "s"} to PSE Bank?\n\n")
            append("Source native format: Let\'s Go Party PB7 (${chosen.size} exact records)\n")
            append("Destination Bank format: Let\'s Go PB7\n")
            append("Exact selected native payload: $totalPayloadBytes bytes\n")
            append("Ordered selected payload SHA-256: $orderedPayloadHash\n")
            append("Duplicate selected payloads sharing Bank entries: $duplicatePayloadCount\n")
            append("Existing matching Bank entries at review: $existingEntryCount\n")
            append("New Bank entries required at review: $newEntryCount\n")
            append("Unique selected payload represented by Bank entries: $uniquePayloadBytes bytes\n")
            append("Repeated selected payload represented by shared Bank entries: $repeatedPayloadBytes bytes\n\n")
            append("Source save SHA-256: $sourceHash\n\n")
            chosen.forEach {
                val sourceOffset = 0x5C00 + it.index * LetsGoPokemonReadOnly.RECORD_SIZE
                val sourceEnd = sourceOffset + it.record.size - 1
                append("• Party slot ${it.position} → stored record #${it.index + 1}: ${it.label.substringAfter(": ")}\n  ${it.bankName}\n")
                append("  Record SHA-256: ${sha256(it.record)}\n")
                append("  Bank entry at review: ${if (it.bankName in existingBankNames) "existing verified" else "new required"}\n")
                append("  Source save byte range: 0x${sourceOffset.toString(16).uppercase()}-0x${sourceEnd.toString(16).uppercase()}\n")
            }
            append("\n$uniqueCount content-addressed Bank entr${if (uniqueCount == 1) "y" else "ies"} will exist after verification. Identical PB7 bytes share one Bank entry. The source save, native stored-list order, party pointers, partner pointer, records, checksums and title identity remain unchanged.")
        }
        val dialog = AlertDialog.Builder(this).setTitle("Review native Party Bank batch")
            .setMessage(message)
            .setNegativeButton("Cancel") { _, _ ->
                status.text = "Cancelled copying ${chosen.size} reviewed Party Bank record${if (chosen.size == 1) "" else "s"}. Nothing was copied."
            }
            .setPositiveButton("Copy ${chosen.size} to PSE Bank") { _, _ -> commit(chosen) }
            .create()
        dialog.setOnCancelListener {
            status.text = "Cancelled copying ${chosen.size} reviewed Party Bank record${if (chosen.size == 1) "" else "s"}. Nothing was copied."
        }
        dialog.show()
    }

    private fun commit(chosen: List<LetsGoPartyBatchDepositCandidate>) {
        if (busy) return
        setBusy(true)
        status.text = "Reopening the source and verifying the complete Bank batch…"
        worker.execute {
            val result = runCatching {
                val current = candidatesFrom(readVerifiedSource())
                val exact = chosen.map { reviewed ->
                    current.firstOrNull {
                        it.position == reviewed.position && it.index == reviewed.index &&
                            it.record.contentEquals(reviewed.record)
                    } ?: error("Party slot ${reviewed.position} changed before copying.")
                }
                SwitchPseBankStore.depositLetsGoBatch(this, exact.map { it.record })
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                status.text = result.fold(
                    onSuccess = {
                        val unique = it.entries.map { file -> file.name }.distinct()
                        "Native Let's Go Party Bank batch verified.\n${unique.size} content-addressed entr${if (unique.size == 1) "y" else "ies"} available; ${it.createdEntries.size} newly created.\n\n" +
                            unique.joinToString("\n") + "\n\nThe source save, Party pointers and every native storage record remain unchanged."
                    },
                    onFailure = { (it.message ?: "The native Bank batch could not be copied.") + "\n\nThe Let's Go save was not changed." }
                )
                if (result.isSuccess) candidates = emptyList()
                setBusy(false)
            }
        }
    }

    private fun readVerifiedSource(): ByteArray {
        val uri = sourceUri ?: error("Reopen the selected Let's Go save from PSE.")
        require(uri.scheme == "content") { "A document source is required." }
        val bytes = LetsGoPseBankRestoreEditing.readSaveBytes(
            contentResolver.openInputStream(uri) ?: error("The source document cannot be read.")
        )
        require(sha256(bytes) == expectedHash) { "The selected save changed. Reopen it from PSE." }
        return bytes
    }

    private fun candidatesFrom(source: ByteArray): List<LetsGoPartyBatchDepositCandidate> {
        val storage = LetsGoStorageReadOnly.read(source)
        val size = LetsGoPokemonReadOnly.RECORD_SIZE
        return storage.party().mapNotNull { partySlot ->
            val slot = partySlot.storage ?: return@mapNotNull null
            val pokemon = (slot.read as? LetsGoSlotRead.Pokemon)?.value ?: return@mapNotNull null
            val offset = 0x5C00 + slot.index * size
            val record = source.copyOfRange(offset, offset + size)
            require(LetsGoPokemonReadOnly.read(record) is LetsGoSlotRead.Pokemon) {
                "Stored record #${slot.index + 1} no longer contains a checksum-valid native PB7."
            }
            val species = LetsGoSpeciesNames.name(pokemon.species)
            val name = pokemon.nickname.takeIf { it.isNotBlank() && it != species }
                ?.let { "$it ($species)" } ?: species
            LetsGoPartyBatchDepositCandidate(
                partySlot.position,
                slot.index,
                "Party ${partySlot.position}: $name • Lv ${pokemon.cachedLevel}" +
                    (if (pokemon.shiny) " • Shiny" else "") +
                    (if (pokemon.isEgg) " • Egg" else "") +
                    " • Stored #${slot.index + 1}" +
                    (if (slot.partner) " • Partner" else ""),
                record,
                "switch_lgpe_${sha256(record)}.pb7"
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
