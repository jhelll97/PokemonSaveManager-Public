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

private data class LetsGoBatchRestoreCandidate(
    val name: String,
    val record: ByteArray,
    val pokemon: LetsGoPokemonRead,
    val sha256: String
)

/** Restores a reviewed selection of exact native PB7 Bank entries into one new save copy. */
class SwitchLetsGoPseBankBatchRestoreActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val createCopyRequest = 2155
    private var sourceUri: Uri? = null
    private var expectedHash: String? = null
    private var candidates: List<LetsGoBatchRestoreCandidate> = emptyList()
    private var availableRecords: Int = 0
    private var readyPlan: LetsGoPseBankBatchRestoreCopyPlan? = null
    private var readySelection: List<LetsGoBatchRestoreCandidate> = emptyList()
    private var pendingPlan: LetsGoPseBankBatchRestoreCopyPlan? = null
    private var pendingSelection: List<LetsGoBatchRestoreCandidate> = emptyList()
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
        root.addView(TextView(this).apply { text = "Let's Go • PSE Bank"; textSize = 24f })
        root.addView(TextView(this).apply { text = "Restore selected native PB7 batch"; textSize = 20f })
        root.addView(TextView(this).apply {
            text = "Choose two or more checksum-valid native Let's Go PB7 Bank entries. PSE binds each exact content-addressed entry to a consecutive unused native storage record, shows the full mapping for review, and writes one new save copy. Existing Pokémon, Party and partner pointers, Pokédex data, source save and Bank entries remain unchanged. Converted entries stay on their explicit one-record Legalise routes."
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
                val storage = LetsGoStorageReadOnly.read(source)
                bankCandidates() to (LetsGoPseBankRestoreEditing.STORAGE_CAPACITY - storage.count)
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                result.onSuccess { (entries, available) ->
                    candidates = entries
                    availableRecords = available
                    choose.text = if (entries.size >= 2 && available >= 2)
                        "Choose up to ${minOf(entries.size, available)} native Bank entries"
                    else "Choose native Bank entries"
                    status.text = when {
                        entries.size < 2 -> "At least two checksum-valid native PB7 Bank entries are required. Converted entries remain available through their explicit Legalise routes."
                        available < 2 -> "At least two unused native Let's Go storage records are required. Existing Pokémon cannot be replaced."
                        else -> "${entries.size} native PB7 Bank entries verified\n${available} unused native storage records available\nSource SHA-256: $expectedHash"
                    }
                }.onFailure {
                    status.text = it.message ?: "The native Bank batch could not be prepared safely."
                }
                setBusy(false)
            }
        }
    }

    private fun showSelection() {
        if (busy || candidates.size < 2 || availableRecords < 2) return
        val selected = BooleanArray(candidates.size)
        val labels = candidates.map { candidate ->
            val species = LetsGoSpeciesNames.name(candidate.pokemon.species)
            val name = candidate.pokemon.nickname.takeIf { it.isNotBlank() && it != species }
                ?.let { "$it ($species)" } ?: species
            "$name • Lv ${candidate.pokemon.cachedLevel}" +
                (if (candidate.pokemon.shiny) " • Shiny" else "") +
                "\n${candidate.name}\nSHA-256: ${candidate.sha256}"
        }.toTypedArray()
        val selectionLimit = minOf(selected.size, availableRecords)
        var bulkButton: Button? = null
        var reviewButton: Button? = null
        fun refreshSelectionActions() {
            val selectedCount = selected.count { it }
            bulkButton?.text = if (selectedCount >= selectionLimit) "Clear all" else "Select available ($selectionLimit)"
            reviewButton?.text = "Review destinations ($selectedCount/$selectionLimit)"
            reviewButton?.isEnabled = selectedCount in 2..selectionLimit
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Choose 2-$selectionLimit native PB7 entries")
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
                    chosen.size < 2 -> status.text = "Choose at least two native PB7 entries. Nothing was written."
                    chosen.size > availableRecords -> status.text = "Choose no more than $availableRecords entries; every restore requires one unused native storage record."
                    else -> {
                        dialog.dismiss()
                        prepareReview(chosen)
                    }
                }
            }
        }
        dialog.show()
    }

    private fun prepareReview(chosen: List<LetsGoBatchRestoreCandidate>) {
        if (busy) return
        setBusy(true)
        status.text = "Reopening every selected Bank entry and binding append-only destinations…"
        worker.execute {
            val result = runCatching {
                val source = readVerifiedSource()
                val current = bankCandidates().associateBy { it.name }
                val exact = chosen.map { reviewed ->
                    current[reviewed.name]?.takeIf { it.record.contentEquals(reviewed.record) }
                        ?: error("${reviewed.name} changed during review.")
                }
                val storage = LetsGoStorageReadOnly.read(source)
                val availableDestinationCount =
                    LetsGoPseBankRestoreEditing.STORAGE_CAPACITY - storage.count
                require(availableDestinationCount >= exact.size) {
                    "There are no longer enough unused native storage records for this batch."
                }
                val plan = LetsGoPseBankBatchRestoreEditing.stage(
                    source, expectedHash ?: error("Reopen the source from PSE."),
                    exact.map { it.record }
                )
                Triple(plan, exact, availableDestinationCount)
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
                    status.text = it.message ?: "The native batch append destinations could not be prepared safely."
                }
            }
        }
    }

    private fun showFinalReview(
        plan: LetsGoPseBankBatchRestoreCopyPlan,
        selection: List<LetsGoBatchRestoreCandidate>,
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
            append("Restore ${selection.size} exact native PB7 Bank entries into one new native Let's Go save copy?\n\n")
            append("Source Bank format: Let's Go PB7 (${selection.size} exact native records)\n")
            append("Destination native format: Let's Go PB7\n")
            append("Verified unused native storage destinations before restore: $availableDestinationCount\n")
            append("Verified unused native storage destinations after restore: ${availableDestinationCount - selection.size}\n")
            append("Exact selected native payload: $totalPayloadBytes bytes\n")
            append("Ordered selected payload SHA-256: $orderedPayloadHash\n")
            append("Expected new copy SHA-256: ${plan.editedSha256}\n\n")
            plan.items.forEachIndexed { index, item ->
                val candidate = selection[index]
                val species = LetsGoSpeciesNames.name(candidate.pokemon.species)
                val genderLabel = when (candidate.pokemon.gender) {
                    0 -> "Male (0)"
                    1 -> "Female (1)"
                    2 -> "Genderless (2)"
                    else -> "Unknown (${candidate.pokemon.gender})"
                }
                val destinationEnd = item.recordOffset + candidate.record.size - 1
                append("• ${candidate.name}\n  $species (#${candidate.pokemon.species}) • Form ${candidate.pokemon.form} • Lv ${candidate.pokemon.cachedLevel} • Shiny: ${if (candidate.pokemon.shiny) "Yes" else "No"} • Gender: $genderLabel • Nature ID: ${candidate.pokemon.nature}\n")
                append("  SHA-256: ${candidate.sha256}\n  → Verified unused destination ${index + 1} of ${selection.size}: " +
                    "Storage slot ${item.storageIndex + 1} " +
                    "(0x${item.recordOffset.toString(16).uppercase()}-0x${destinationEnd.toString(16).uppercase()}; " +
                    "${candidate.record.size} bytes)\n")
            }
            append("\nSource save SHA-256: $expectedHash\n")
            append("Only the reviewed unused 260-byte PB7 records, the two-byte storage count, and native block 8 and block 9 CRCs may change. Existing Pokémon, Party and partner pointers, Pokédex data, source bytes, title identity and selected Bank entries remain exact. PSE retains a verified recovery backup, reopens the persisted copy, and removes a failed copy when possible. Choose a NEW empty document.")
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
                            this, SwitchGameFamily.LETS_GO_PIKACHU_EEVEE, original
                        )
                        backupName = backup.file.name
                        SwitchSafeBackupStore.readVerified(
                            this, SwitchGameFamily.LETS_GO_PIKACHU_EEVEE, backup.file, backup.sha256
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
                        "${plan.items.size} native Let's Go Bank entries restored and reopened successfully.\n" +
                            plan.items.joinToString("\n") { "Storage slot ${it.storageIndex + 1} • ${it.bankSha256}" } +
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
                availableRecords = 0
                setBusy(false)
            }
        }
    }

    private fun inspectVerifiedCopy() {
        if (busy) return
        val (uri, hash) = verifiedCopy ?: return
        startActivity(Intent(this, SwitchReadOnlyActivity::class.java).setData(uri)
            .putExtra("pse.switch.family", SwitchGameFamily.LETS_GO_PIKACHU_EEVEE.name)
            .putExtra("pse.switch.sha256", hash)
            .putExtra("pse.switch.section", "storage")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    private fun readVerifiedSource(): ByteArray {
        val uri = sourceUri ?: error("Reopen the selected Let's Go save from PSE.")
        require(uri.scheme == "content") { "A document source is required." }
        val bytes = LetsGoPseBankRestoreEditing.readSaveBytes(
            contentResolver.openInputStream(uri) ?: error("The source document cannot be read.")
        )
        require(LetsGoPseBankRestoreEditing.sha256(bytes) == expectedHash) {
            "The selected save changed. Reopen it from PSE."
        }
        return bytes
    }

    private fun readDocument(uri: Uri): ByteArray = LetsGoPseBankRestoreEditing.readDocumentBytes(
        contentResolver.openInputStream(uri) ?: error("The document cannot be read.")
    )

    private fun bankCandidates(): List<LetsGoBatchRestoreCandidate> {
        val directory = File(filesDir, "pse_bank").apply { mkdirs() }.canonicalFile
        return directory.listFiles()?.filter {
            it.isFile && it.name.startsWith("switch_lgpe_") && it.extension.equals("pb7", true)
        }?.sortedBy { it.name }?.map { listed ->
            val file = listed.canonicalFile
            require(file.parentFile == directory) { "A PSE Bank entry escaped native storage." }
            val record = file.readBytes()
            val hash = LetsGoPseBankRestoreEditing.sha256(record)
            require(file.name == "switch_lgpe_${hash}.pb7") {
                "${file.name} no longer matches its native PB7 bytes."
            }
            LetsGoBatchRestoreCandidate(
                file.name, record, LetsGoPseBankRestoreEditing.inspectBankRecord(record), hash
            )
        }.orEmpty()
    }

    private fun readExactBankRecords(selection: List<LetsGoBatchRestoreCandidate>): List<ByteArray> {
        val current = bankCandidates().associateBy { it.name }
        return selection.map { reviewed ->
            current[reviewed.name]?.takeIf { it.record.contentEquals(reviewed.record) }?.record
                ?: error("${reviewed.name} changed after review.")
        }
    }

    private fun setBusy(value: Boolean) {
        busy = value
        choose.isEnabled = !value && candidates.size >= 2 && availableRecords >= 2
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
