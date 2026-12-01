package com.example.pokemonsavemanager

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors

private data class LegendsArceusBatchRestoreCandidate(
    val name: String,
    val record: ByteArray,
    val pokemon: LegendsArceusPokemonRead,
    val sha256: String
)

/** Restores a reviewed selection of exact native PA8 Bank entries into one new save copy. */
class SwitchLegendsArceusPseBankBatchRestoreActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val createCopyRequest = 2152
    private var sourceUri: Uri? = null
    private var expectedHash: String? = null
    private var candidates: List<LegendsArceusBatchRestoreCandidate> = emptyList()
    private var emptyDestinations: List<LegendsArceusPseBankDestination> = emptyList()
    private var readyPlan: LegendsArceusPseBankBatchRestoreCopyPlan? = null
    private var readySelection: List<LegendsArceusBatchRestoreCandidate> = emptyList()
    private var pendingPlan: LegendsArceusPseBankBatchRestoreCopyPlan? = null
    private var pendingSelection: List<LegendsArceusBatchRestoreCandidate> = emptyList()
    private var verifiedCopy: Pair<Uri, String>? = null
    private var busy = false
    private lateinit var status: TextView
    private lateinit var choose: Button
    private lateinit var inspectCopy: Button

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
        root.addView(TextView(this).apply { text = "Legends: Arceus • PSE Bank"; textSize = 24f })
        root.addView(TextView(this).apply { text = "Restore selected native PA8 batch"; textSize = 20f })
        root.addView(TextView(this).apply {
            text = "Choose two or more checksum-valid native Legends: Arceus PA8 Bank entries. PSE binds each exact content-addressed entry to a distinct empty pasture slot, shows the full mapping for review, and writes one new save copy. Existing slots, Party data, source save and Bank entries remain unchanged. Converted entries stay on their explicit one-record Legalise routes."
            textSize = 16f
        })
        status = TextView(this).apply {
            text = "Reopening the source and native Bank entries…"
            textSize = 16f
            setTextIsSelectable(true)
        }
        root.addView(status)
        choose = Button(this).apply {
            text = "Choose native Bank entries"
            isEnabled = false
            setOnClickListener { showSelection() }
        }
        root.addView(choose)
        inspectCopy = Button(this).apply {
            text = "Inspect verified copy"
            visibility = android.view.View.GONE
            setOnClickListener { inspectVerifiedCopy() }
        }
        root.addView(inspectCopy)
        root.addView(Button(this).apply { text = "Back to PSE Bank"; setOnClickListener { if (!busy) finish() } })
        setContentView(ScrollView(this).apply { addView(root) })
        loadCandidates()
    }

    private fun loadCandidates() {
        setBusy(true)
        worker.execute {
            val result = runCatching {
                val source = readVerifiedSource()
                bankCandidates() to LegendsArceusPseBankRestoreEditing.emptyDestinations(source)
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                result.onSuccess { (entries, destinations) ->
                    candidates = entries
                    emptyDestinations = destinations
                    choose.text = if (entries.size >= 2 && destinations.size >= 2)
                        "Choose up to ${minOf(entries.size, destinations.size)} native Bank entries"
                    else "Choose native Bank entries"
                    status.text = when {
                        entries.size < 2 -> "At least two checksum-valid native PA8 Bank entries are required. Converted entries remain available through their explicit Legalise routes."
                        destinations.size < 2 -> "At least two empty native Legends: Arceus pasture slots are required. No occupied slot can be replaced."
                        else -> "${entries.size} native PA8 Bank entries verified\n${destinations.size} empty native pasture slots available\nSource SHA-256: $expectedHash"
                    }
                }.onFailure {
                    status.text = it.message ?: "The native Bank batch could not be prepared safely."
                }
                setBusy(false)
            }
        }
    }

    private fun showSelection() {
        if (busy || candidates.size < 2 || emptyDestinations.size < 2) return
        val selected = BooleanArray(candidates.size)
        val labels = candidates.map { candidate ->
            val species = LegendsArceusSpeciesNames.name(candidate.pokemon.species)
            val name = candidate.pokemon.nickname.takeIf { it.isNotBlank() && it != species }
                ?.let { "$it ($species)" } ?: species
            "$name" + (if (candidate.pokemon.shiny) " • Shiny" else "") +
                (if (candidate.pokemon.isAlpha) " • Alpha" else "") +
                "\n${candidate.name}\nSHA-256: ${candidate.sha256}"
        }.toTypedArray()
        val selectionLimit = minOf(selected.size, emptyDestinations.size)
        var bulkButton: Button? = null
        var reviewButton: Button? = null
        fun refreshSelectionActions() {
            val selectedCount = selected.count { it }
            bulkButton?.text = if (selectedCount >= selectionLimit) "Clear all" else "Select available ($selectionLimit)"
            reviewButton?.text = "Review destinations ($selectedCount/$selectionLimit)"
            reviewButton?.isEnabled = selectedCount in 2..selectionLimit
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Choose 2-$selectionLimit native PA8 entries")
            .setMultiChoiceItems(labels, selected) { _, index, checked ->
                selected[index] = checked
                refreshSelectionActions()
            }
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Select available", null)
            .setPositiveButton("Review destinations (0/$selectionLimit)", null)
            .create()
        dialog.setOnShowListener {
            bulkButton = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
            reviewButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            refreshSelectionActions()
            bulkButton?.setOnClickListener {
                if (selected.count { it } >= selectionLimit) {
                    selected.indices.forEach { index ->
                        selected[index] = false
                        dialog.listView.setItemChecked(index, false)
                    }
                } else {
                    var remaining = selectionLimit - selected.count { it }
                    selected.indices.forEach { index ->
                        if (!selected[index] && remaining > 0) {
                            selected[index] = true
                            dialog.listView.setItemChecked(index, true)
                            remaining -= 1
                        }
                    }
                }
                refreshSelectionActions()
            }
            reviewButton?.setOnClickListener {
                val chosen = candidates.filterIndexed { index, _ -> selected[index] }
                when {
                    chosen.size < 2 -> status.text = "Choose at least two native PA8 entries. Nothing was written."
                    chosen.size > emptyDestinations.size -> status.text = "Choose no more than ${emptyDestinations.size} entries; every restore requires a distinct empty slot."
                    else -> {
                        dialog.dismiss()
                        prepareReview(chosen)
                    }
                }
            }
        }
        dialog.show()
    }

    private fun prepareReview(chosen: List<LegendsArceusBatchRestoreCandidate>) {
        if (busy) return
        setBusy(true)
        status.text = "Reopening every selected Bank entry and binding empty destinations…"
        worker.execute {
            val result = runCatching {
                val source = readVerifiedSource()
                val current = bankCandidates().associateBy { it.name }
                val exact = chosen.map { reviewed ->
                    current[reviewed.name]?.takeIf { it.record.contentEquals(reviewed.record) }
                        ?: error("${reviewed.name} changed during review.")
                }
                val availableDestinations = LegendsArceusPseBankRestoreEditing.emptyDestinations(source)
                require(availableDestinations.size >= exact.size) {
                    "There are no longer enough empty pasture slots for this batch."
                }
                val destinations = availableDestinations.take(exact.size)
                val plan = LegendsArceusPseBankBatchRestoreEditing.stage(
                    source, expectedHash ?: error("Reopen the source from PSE."),
                    exact.map { it.record }, destinations
                )
                Triple(plan, exact, availableDestinations.size)
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                setBusy(false)
                result.onSuccess { (plan, exact, availableDestinationCount) ->
                    readyPlan = plan
                    readySelection = exact
                    showFinalReview(plan, exact, availableDestinationCount)
                }.onFailure {
                    readyPlan = null
                    readySelection = emptyList()
                    status.text = it.message ?: "The native batch destinations could not be prepared safely."
                }
            }
        }
    }

    private fun showFinalReview(
        plan: LegendsArceusPseBankBatchRestoreCopyPlan,
        selection: List<LegendsArceusBatchRestoreCandidate>,
        availableDestinationCount: Int
    ) {
        if (busy || plan !== readyPlan || selection != readySelection) return
        setBusy(true)
        var dispatched = false
        val totalPayloadBytes = selection.sumOf { it.record.size }
        val orderedPayloadHash = MessageDigest.getInstance("SHA-256").run {
            selection.forEach { update(it.record) }
            digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        }
        val message = buildString {
            append("Restore ${selection.size} exact native PA8 Bank entries into one new Legends: Arceus save copy?\n\n")
            append("Source Bank format: Legends: Arceus PA8 (${selection.size} exact native records)\n")
            append("Destination native format: Legends: Arceus PA8\n")
            append("Verified empty pasture destinations before restore: $availableDestinationCount\n")
            append("Verified empty pasture destinations after restore: ${availableDestinationCount - selection.size}\n")
            append("Exact selected native payload: $totalPayloadBytes bytes\n")
            append("Ordered selected payload SHA-256: $orderedPayloadHash\n")
            append("Expected new copy SHA-256: ${plan.editedSha256}\n\n")
            plan.items.forEachIndexed { index, item ->
                val candidate = selection[index]
                val species = LegendsArceusSpeciesNames.name(candidate.pokemon.species)
                val genderLabel = when (candidate.pokemon.gender) {
                    0 -> "Male (0)"
                    1 -> "Female (1)"
                    2 -> "Genderless (2)"
                    else -> "Unknown (${candidate.pokemon.gender})"
                }
                val destinationSize = candidate.record.size - item.partyTailBytes
                val destinationEnd = item.absoluteOffset + destinationSize - 1
                val destinationZeroBased = item.position - 1
                val destinationGrid = "row ${destinationZeroBased / 6 + 1}, column ${destinationZeroBased % 6 + 1}"
                append("• ${candidate.name}\n  $species (#${candidate.pokemon.species}) • Form ${candidate.pokemon.form} • Shiny: ${if (candidate.pokemon.shiny) "Yes" else "No"} • Gender: $genderLabel • Nature ID: ${candidate.pokemon.nature} • Stat Nature ID: ${candidate.pokemon.statNature} • Ball ID: ${candidate.pokemon.ball}" +
                    (if (candidate.pokemon.isAlpha) " • Alpha" else "") + "\n")
                append("  SHA-256: ${candidate.sha256}\n  → Verified empty destination ${index + 1} of ${selection.size}: Pasture ${item.pasture}, slot ${item.position} • $destinationGrid (0x${item.absoluteOffset.toString(16).uppercase()}-0x${destinationEnd.toString(16).uppercase()}; $destinationSize bytes)")
                if (item.partyTailBytes > 0) append(" • ${item.partyTailBytes}-byte Party cache retained in Bank only")
                append("\n")
            }
            append("\nSource save SHA-256: $expectedHash\n")
            append("Only these previously empty 360-byte stored-PA8 destinations and the native SHA-256 footer may change. A selected 376-byte Party PA8 keeps its 16-byte Party cache byte-exact in Bank while only its exact 360-byte stored core enters the pasture. Every occupied pasture slot, Party data, source byte, title identity and selected Bank entry remains exact. PSE retains a verified recovery backup, reopens the persisted copy, and removes a failed copy when possible. Choose a NEW empty document.")
        }
        AlertDialog.Builder(this).setTitle("Review native Bank batch restore")
            .setMessage(message)
            .setNegativeButton("Cancel", null)
            .setOnDismissListener { if (!dispatched) setBusy(false) }
            .setPositiveButton("Choose new copy (${selection.size})") { _, _ ->
                if (!dispatched && !isFinishing && !isDestroyed) {
                    dispatched = true
                    pendingPlan = plan
                    pendingSelection = selection
                    verifiedCopy = null
                    inspectCopy.visibility = android.view.View.GONE
                    try {
                        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                            type = "application/octet-stream"
                            addCategory(Intent.CATEGORY_OPENABLE)
                            putExtra(Intent.EXTRA_TITLE, "SaveData.bin")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                        }, createCopyRequest)
                    } catch (failure: Exception) {
                        pendingPlan = null
                        pendingSelection = emptyList()
                        setBusy(false)
                        status.text = failure.message ?: "The save picker could not be opened. Nothing was written."
                    }
                }
            }.show()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != createCopyRequest) return
        val plan = pendingPlan
        val selection = pendingSelection
        pendingPlan = null
        pendingSelection = emptyList()
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null || plan == null || selection.isEmpty()) {
            status.text = "Save cancelled or review expired. Nothing was written."
            setBusy(false)
            return
        }
        if (uri.scheme != "content" || uri == sourceUri) {
            status.text = "Choose a new document separate from the source. Nothing was written."
            setBusy(false)
            return
        }
        setBusy(true)
        status.text = "Saving and reopening ${selection.size} reviewed native Bank entries…"
        worker.execute {
            var backupName: String? = null
            val result = runCatching {
                plan.saveNewCopy(
                    readSource = { readVerifiedSource() },
                    readBankRecords = { readExactBankRecords(selection) },
                    retainBackup = { original ->
                        val backup = SwitchSafeBackupStore.createVerified(
                            this, SwitchGameFamily.LEGENDS_ARCEUS, original
                        )
                        backupName = backup.file.name
                        SwitchSafeBackupStore.readVerified(
                            this, SwitchGameFamily.LEGENDS_ARCEUS, backup.file, backup.sha256
                        )
                    },
                    readDestination = { readDocument(uri) },
                    writeDestination = { edited ->
                        val output = contentResolver.openOutputStream(uri, "wt")
                            ?: error("The new document is not writable.")
                        output.use { it.write(edited); it.flush() }
                    },
                    discardDestination = { DocumentsContract.deleteDocument(contentResolver, uri) }
                )
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                verifiedCopy = result.getOrNull()?.let { uri to plan.editedSha256 }
                inspectCopy.visibility = if (verifiedCopy != null) android.view.View.VISIBLE else android.view.View.GONE
                inspectCopy.text = if (verifiedCopy != null) "Inspect verified copy (${plan.items.size})" else "Inspect verified copy"
                status.text = result.fold(
                    onSuccess = {
                        "${plan.items.size} native Legends: Arceus Bank entries restored and reopened successfully.\n" +
                            plan.items.joinToString("\n") { "Pasture ${it.pasture}, slot ${it.position} • ${it.bankSha256}" } +
                            "\nNew copy SHA-256: ${plan.editedSha256}\nRecovery backup: $backupName\nOriginal source and all Bank entries unchanged."
                    },
                    onFailure = {
                        (it.message ?: "The native Bank batch restore copy could not be verified.") +
                            "\nRecovery backup: ${backupName ?: "not created"}"
                    }
                )
                readyPlan = null
                readySelection = emptyList()
                candidates = emptyList()
                emptyDestinations = emptyList()
                setBusy(false)
            }
        }
    }

    private fun inspectVerifiedCopy() {
        if (busy) return
        val (uri, hash) = verifiedCopy ?: return
        startActivity(Intent(this, SwitchReadOnlyActivity::class.java).setData(uri)
            .putExtra("pse.switch.family", SwitchGameFamily.LEGENDS_ARCEUS.name)
            .putExtra("pse.switch.sha256", hash)
            .putExtra("pse.switch.section", "storage")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    private fun readVerifiedSource(): ByteArray {
        val uri = sourceUri ?: error("Reopen the selected Legends: Arceus save from PSE.")
        require(uri.scheme == "content") { "A document source is required." }
        val bytes = LegendsArceusPseBankRestoreEditing.readSaveBytes(
            contentResolver.openInputStream(uri) ?: error("The source document cannot be read.")
        )
        require(LegendsArceusPseBankRestoreEditing.sha256(bytes) == expectedHash) {
            "The selected save changed. Reopen it from PSE."
        }
        return bytes
    }

    private fun readDocument(uri: Uri): ByteArray = LegendsArceusPseBankRestoreEditing.readDocumentBytes(
        contentResolver.openInputStream(uri) ?: error("The document cannot be read.")
    )

    private fun bankCandidates(): List<LegendsArceusBatchRestoreCandidate> {
        val directory = File(filesDir, "pse_bank").apply { mkdirs() }.canonicalFile
        return directory.listFiles()?.filter {
            it.isFile && it.name.startsWith("switch_pla_") && it.extension.equals("pa8", true)
        }?.sortedBy { it.name }?.map { listed ->
            val file = listed.canonicalFile
            require(file.parentFile == directory) { "A PSE Bank entry escaped native storage." }
            val record = file.readBytes()
            val hash = LegendsArceusPseBankRestoreEditing.sha256(record)
            require(file.name == "switch_pla_${hash}.pa8") {
                "${file.name} no longer matches its native PA8 bytes."
            }
            LegendsArceusBatchRestoreCandidate(
                file.name, record, LegendsArceusPseBankRestoreEditing.inspectBankRecord(record), hash
            )
        }.orEmpty()
    }

    private fun readExactBankRecords(selection: List<LegendsArceusBatchRestoreCandidate>): List<ByteArray> {
        val current = bankCandidates().associateBy { it.name }
        return selection.map { reviewed ->
            current[reviewed.name]?.takeIf { it.record.contentEquals(reviewed.record) }?.record
                ?: error("${reviewed.name} changed after review.")
        }
    }

    private fun setBusy(value: Boolean) {
        busy = value
        choose.isEnabled = !value && candidates.size >= 2 && emptyDestinations.size >= 2
        inspectCopy.isEnabled = !value && verifiedCopy != null
    }

    @Deprecated("Legacy Activity back callback")
    override fun onBackPressed() { if (!busy) super.onBackPressed() }
    override fun onDestroy() {
        pendingPlan = null
        pendingSelection = emptyList()
        worker.shutdown()
        super.onDestroy()
    }
}
