package com.example.pokemonsavemanager

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.util.concurrent.Executors

private data class LegendsArceusBankPreparation(
    val pokemon: LegendsArceusPokemonRead,
    val destinations: List<LegendsArceusPseBankDestination>,
    val sourceBankHash: String,
    val nativeRecordHash: String,
    val effects: List<String>,
    val registerObtained: Boolean
)

/** Restores one native PA8 or explicitly reviewed cross-generation conversion into a new save copy. */
class SwitchLegendsArceusPseBankRestoreActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val createCopyRequest = 2151
    private var sourceUri: Uri? = null
    private var expectedHash: String? = null
    private var bankEntryName: String? = null
    private var expectedBankSourceHash: String? = null
    private var conversionEffects: List<String> = emptyList()
    private var registerConvertedObtained = false
    private var readyDestinations: List<LegendsArceusPseBankDestination> = emptyList()
    private var readyPlan: LegendsArceusPseBankRestoreCopyPlan? = null
    private var pendingPlan: LegendsArceusPseBankRestoreCopyPlan? = null
    private var verifiedCopy: Pair<Uri, String>? = null
    private var busy = false
    private lateinit var status: TextView
    private lateinit var review: Button
    private lateinit var firstEmpty: Button
    private lateinit var inspectCopy: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sourceUri = intent?.data
        expectedHash = intent?.getStringExtra("pse.switch.sha256")
        bankEntryName = intent?.getStringExtra("pse.bank.entry")
        expectedBankSourceHash = intent?.getStringExtra("pse.bank.sha256")
        if (sourceUri == null || expectedHash.isNullOrBlank() || bankEntryName.isNullOrBlank()) {
            finish()
            return
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad * 2, pad, pad)
        }
        root.addView(TextView(this).apply { text = "Legends: Arceus • PSE Bank"; textSize = 24f })
        root.addView(TextView(this).apply { text = "Restore to Pastures"; textSize = 20f })
        root.addView(TextView(this).apply {
            text = "PSE restores one checksum-valid native PA8 stored core to an empty pasture slot you choose in a new save copy. " +
                "Native PA8 entries remain byte-exact. Eligible Gen 1 PSE1, Gen 2 PSE2, Gen 3 PK3, Gen 4 PK4, Gen 5 PK5, Gen 6 PK6, Gen 7 PK7, Let's Go PB7, Sword/Shield PK8, BDSP PB8, Scarlet/Violet PK9, and Legends: Z-A PA9 entries require an explicit Legalise review that lists every retained, reset, or omitted field. " +
                "Unsupported species, forms, items, moves, limits, or text remain blocked; this PSE conversion does not certify encounter, ability, or moveset legality."
            textSize = 16f
        })
        status = TextView(this).apply {
            text = "Validating the selected source and PSE Bank entry…"
            textSize = 16f
            setTextIsSelectable(true)
        }
        root.addView(status)
        review = Button(this).apply {
            text = "Choose destination & review"
            isEnabled = false
            setOnClickListener { showDestinationPasturePicker() }
        }
        root.addView(review)
        firstEmpty = Button(this).apply {
            text = "Review first empty slot"
            isEnabled = false
            setOnClickListener {
                readyDestinations.firstOrNull()?.let { destination ->
                    prepareDestinationReview(destination)
                }
            }
        }
        root.addView(firstEmpty)
        inspectCopy = Button(this).apply {
            text = "Inspect verified copy"
            visibility = android.view.View.GONE
            setOnClickListener { inspectVerifiedCopy() }
        }
        root.addView(inspectCopy)
        root.addView(Button(this).apply { text = "Back to PSE Bank"; setOnClickListener { if (!busy) finish() } })
        OmegaRubyUi.styleWorkflowScreen(this, root, status)
        setContentView(OmegaRubyUi.scrollingPage(this, root))

        setBusy(true)
        worker.execute {
            val result = runCatching {
                val source = readSource()
                val hash = expectedHash ?: error("Reopen the source from PSE.")
                require(LegendsArceusPseBankRestoreEditing.sha256(source) == hash) {
                    "The source changed. Reopen it from PSE."
                }
                val bankSource = readBankSource()
                val bankSourceHash = LegendsArceusPseBankRestoreEditing.sha256(bankSource)
                expectedBankSourceHash = bankSourceHash
                val bankEntry = bankFile()
                val prepared = prepareBankRecord(bankSource, source)
                val pokemon = LegendsArceusPseBankRestoreEditing.inspectBankRecord(prepared.first)
                val destinations = LegendsArceusPseBankRestoreEditing.emptyDestinations(source)
                require(destinations.isNotEmpty()) {
                    "All ${LegendsArceusPseBankRestoreEditing.STORAGE_CAPACITY} native Legends: Arceus pasture slots are occupied."
                }
                val native = bankEntry.name.startsWith("switch_pla_") &&
                    bankEntry.extension.equals("pa8", true)
                val nativeHasDexRecord = native &&
                    LegendsArceusPokedexReadOnly.read(source).entries.any {
                        it.speciesId == pokemon.species
                    }
                LegendsArceusBankPreparation(
                    pokemon, destinations, bankSourceHash,
                    LegendsArceusPseBankRestoreEditing.sha256(prepared.first), prepared.second,
                    nativeHasDexRecord ||
                        bankEntry.extension.equals("pk7", true) ||
                        bankEntry.extension.equals("pb7", true) ||
                        bankEntry.extension.equals("pk8", true) ||
                        bankEntry.extension.equals("pb8", true) ||
                        bankEntry.extension.equals("pk9", true) ||
                        bankEntry.extension.equals("pa9", true) ||
                        bankEntry.extension.equals("pse1", true) ||
                        bankEntry.extension.equals("pse2", true) ||
                        bankEntry.extension.equals("pk3", true) ||
                        bankEntry.extension.equals("pk4", true) ||
                        bankEntry.extension.equals("pk5", true) ||
                        bankEntry.extension.equals("pk6", true)
                )
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                result.onSuccess { prepared ->
                    val firstDestination = prepared.destinations.first()
                    val firstZeroBased = firstDestination.position - 1
                    val firstGrid = "row ${firstZeroBased / 6 + 1}, column ${firstZeroBased % 6 + 1}"
                    readyDestinations = prepared.destinations
                    review.text = "Choose destination (${prepared.destinations.size} empty) & review"
                    firstEmpty.text = "Review first empty: Pasture ${firstDestination.pasture} of ${LegendsArceusPseBankRestoreEditing.PASTURE_COUNT}, slot ${firstDestination.position} of ${LegendsArceusPseBankRestoreEditing.SLOTS_PER_PASTURE} • $firstGrid"
                    conversionEffects = prepared.effects
                    registerConvertedObtained = prepared.registerObtained
                    status.text = "Native source and Bank integrity verified\n" +
                        "${LegendsArceusSpeciesNames.name(prepared.pokemon.species)} (#${prepared.pokemon.species}) • EXP ${prepared.pokemon.experience}\n" +
                        "${prepared.destinations.size} empty native destination slots available\n" +
                        "First empty shortcut target: Pasture ${firstDestination.pasture} of ${LegendsArceusPseBankRestoreEditing.PASTURE_COUNT}, slot ${firstDestination.position} of ${LegendsArceusPseBankRestoreEditing.SLOTS_PER_PASTURE} • $firstGrid\n" +
                        "Source SHA-256: ${expectedHash}\nBank source SHA-256: ${prepared.sourceBankHash}\n" +
                        "Prepared PA8 SHA-256: ${prepared.nativeRecordHash}" +
                        if (prepared.effects.isEmpty()) "" else "\n\nPSE conversion Legalise effects\n• " +
                            prepared.effects.joinToString("\n• ")
                }.onFailure { status.text = it.message ?: "The PSE Bank restore could not be prepared safely." }
                setBusy(false)
            }
        }
    }

    private fun setBusy(value: Boolean) {
        busy = value
        review.isEnabled = !value && readyDestinations.isNotEmpty()
        firstEmpty.isEnabled = !value && readyDestinations.isNotEmpty()
        inspectCopy.isEnabled = !value && verifiedCopy != null
    }

    private fun showDestinationPasturePicker() {
        if (busy || readyDestinations.isEmpty()) return
        val pastures = readyDestinations.groupBy { it.pasture }.toSortedMap()
        val labels = pastures.map { (pasture, slots) ->
            "Pasture $pasture of ${LegendsArceusPseBankRestoreEditing.PASTURE_COUNT} • ${slots.size} empty slot${if (slots.size == 1) "" else "s"}"
        }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Choose Legends: Arceus Pasture")
            .setItems(labels) { _, index ->
                val pasture = pastures.keys.elementAt(index)
                showDestinationSlotPicker(pasture, pastures.getValue(pasture))
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun showDestinationSlotPicker(
        pasture: Int,
        destinations: List<LegendsArceusPseBankDestination>
    ) {
        if (busy) return
        val labels = destinations.map {
            val zeroBased = it.position - 1
            "Slot ${it.position} of ${LegendsArceusPseBankRestoreEditing.SLOTS_PER_PASTURE} • row ${zeroBased / 6 + 1}, column ${zeroBased % 6 + 1}"
        }.toTypedArray()
        AlertDialog.Builder(this).setTitle(
            "Pasture $pasture of ${LegendsArceusPseBankRestoreEditing.PASTURE_COUNT} • choose empty slot"
        )
            .setItems(labels) { _, index -> prepareDestinationReview(destinations[index]) }
            .setNegativeButton("Back") { _, _ -> showDestinationPasturePicker() }
            .show()
    }

    private fun prepareDestinationReview(destination: LegendsArceusPseBankDestination) {
        if (busy || destination !in readyDestinations) return
        setBusy(true)
        val destinationZeroBased = destination.position - 1
        val destinationGrid = "row ${destinationZeroBased / 6 + 1}, column ${destinationZeroBased % 6 + 1}"
        status.text = "Binding Pasture ${destination.pasture} of ${LegendsArceusPseBankRestoreEditing.PASTURE_COUNT}, slot ${destination.position} of ${LegendsArceusPseBankRestoreEditing.SLOTS_PER_PASTURE} • $destinationGrid to the restore review…"
        worker.execute {
            val result = runCatching {
                val source = readSource()
                val hash = expectedHash ?: error("Reopen the source from PSE.")
                val bank = readBankRecord()
                val availableDestinationCount =
                    LegendsArceusPseBankRestoreEditing.emptyDestinations(source).size
                val plan = LegendsArceusPseBankRestoreEditing.stage(
                    source, hash, bank, destination.pasture, destination.position,
                    registerObtained = registerConvertedObtained
                )
                plan to availableDestinationCount
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                result.onSuccess { (plan, availableDestinationCount) ->
                    readyPlan = plan
                    setBusy(false)
                    showReview(plan, availableDestinationCount)
                }.onFailure {
                    readyPlan = null
                    status.text = it.message ?: "The selected destination could not be prepared safely."
                    setBusy(false)
                }
            }
        }
    }

    private fun readSource(): ByteArray {
        val uri = sourceUri ?: error("Reopen the source from PSE.")
        require(uri.scheme == "content") { "A document source is required." }
        return LegendsArceusPseBankRestoreEditing.readSaveBytes(
            contentResolver.openInputStream(uri) ?: error("The source document cannot be read.")
        )
    }

    private fun readDocument(uri: Uri): ByteArray = LegendsArceusPseBankRestoreEditing.readDocumentBytes(
        contentResolver.openInputStream(uri) ?: error("The document cannot be read.")
    )

    private fun bankFile(): File {
        val name = bankEntryName ?: error("Reopen PSE Bank.")
        val directory = File(filesDir, "pse_bank").canonicalFile
        val entry = File(directory, name).canonicalFile
        val native = entry.name.startsWith("switch_pla_") && entry.extension.equals("pa8", true)
        val gen1 = entry.name.startsWith("pse1_") && entry.extension.equals("pse1", true)
        val gen2 = entry.extension.equals("pse2", true)
        val gen3 = entry.extension.equals("pk3", true)
        val gen4 = entry.extension.equals("pk4", true)
        val gen5 = entry.extension.equals("pk5", true)
        val gen6 = entry.extension.equals("pk6", true)
        val gen7 = entry.extension.equals("pk7", true)
        val letsGo = entry.name.startsWith("switch_lgpe_") && entry.extension.equals("pb7", true)
        val swordShield = entry.name.startsWith("switch_swsh_") && entry.extension.equals("pk8", true)
        val bdsp = entry.name.startsWith("switch_bdsp_") && entry.extension.equals("pb8", true)
        val scarletViolet = entry.name.startsWith("switch_sv_") && entry.extension.equals("pk9", true)
        val legendsZa = entry.name.startsWith("switch_za_") && entry.extension.equals("pa9", true)
        require(entry.parentFile == directory && entry.isFile &&
            (native || gen1 || gen2 || gen3 || gen4 || gen5 || gen6 || gen7 || letsGo || swordShield || bdsp || scarletViolet || legendsZa)
        ) {
            "This is not a current Legends: Arceus, Gen 1, Gen 2, Gen 3, Gen 4, Gen 5, Gen 6, Gen 7, Let's Go, Sword/Shield, BDSP, Scarlet/Violet, or Legends: Z-A PSE Bank entry."
        }
        if (gen1 || gen2 || gen3 || gen4 || gen5 || gen6 || gen7 || letsGo || swordShield || bdsp || scarletViolet || legendsZa) require(intent.getBooleanExtra("pse.bank.legalise", false)) {
            "Review and explicitly choose the disclosed PSE Legalise conversion from PSE Bank."
        }
        return entry
    }

    private fun readBankSource(): ByteArray {
        val entry = bankFile()
        val native = entry.name.startsWith("switch_pla_") &&
            entry.extension.equals("pa8", true)
        val gen1 = entry.name.startsWith("pse1_") &&
            entry.extension.equals("pse1", true)
        val gen2 = entry.extension.equals("pse2", true)
        val gen3 = entry.extension.equals("pk3", true)
        val gen4 = entry.extension.equals("pk4", true)
        val gen5 = entry.extension.equals("pk5", true)
        val gen6 = entry.extension.equals("pk6", true)
        val letsGo = entry.name.startsWith("switch_lgpe_") &&
            entry.extension.equals("pb7", true)
        val bdsp = entry.name.startsWith("switch_bdsp_") &&
            entry.extension.equals("pb8", true)
        val swordShield = entry.name.startsWith("switch_swsh_") &&
            entry.extension.equals("pk8", true)
        val scarletViolet = entry.name.startsWith("switch_sv_") &&
            entry.extension.equals("pk9", true)
        val legendsZa = entry.name.startsWith("switch_za_") &&
            entry.extension.equals("pa9", true)
        if (native || gen1 || gen2 || gen3 || gen4 || gen5 || gen6 ||
            entry.extension.equals("pk7", true) || letsGo || bdsp ||
            swordShield || scarletViolet || legendsZa
        ) {
            require(!expectedBankSourceHash.isNullOrBlank()) {
                "The reviewed PSE Bank hash is missing. Reopen PSE Bank."
            }
        }
        val bytes = entry.readBytes()
        expectedBankSourceHash?.let {
            require(LegendsArceusPseBankRestoreEditing.sha256(bytes) == it) {
                "The preserved PSE Bank source changed. Reopen PSE Bank."
            }
        }
        return bytes
    }

    private fun prepareBankRecord(
        source: ByteArray,
        destination: ByteArray
    ): Pair<ByteArray, List<String>> {
        val entry = bankFile()
        if (entry.extension.equals("pse1", true)) {
            val metadata = Gen1ToSwordShieldMetadata(
                intent.getIntExtra("pse.gen1.friendship", -1),
                intent.getIntExtra("pse.gen1.gender_rate", -2),
                intent.getIntExtra("pse.gen1.ability_id", 0),
                intent.getIntExtra("pse.gen1.ability_number", 0)
            )
            val converted = Gen1ToLegendsArceusPa8.review(
                source, LegendsArceusTrainerReadOnly.read(destination), metadata
            )
            return converted.nativeRecord to converted.effects
        }
        if (entry.extension.equals("pse2", true)) {
            val metadata = Gen1ToSwordShieldMetadata(
                intent.getIntExtra("pse.gen2.friendship", -1),
                intent.getIntExtra("pse.gen2.gender_rate", -2),
                intent.getIntExtra("pse.gen2.ability_id", 0),
                intent.getIntExtra("pse.gen2.ability_number", 0)
            )
            val converted = Gen2ToLegendsArceusPa8.review(
                source, LegendsArceusTrainerReadOnly.read(destination), metadata
            )
            return converted.nativeRecord to converted.effects
        }
        if (entry.extension.equals("pk3", true)) {
            val metadata = Gen1ToSwordShieldMetadata(
                intent.getIntExtra("pse.gen3.friendship", -1),
                intent.getIntExtra("pse.gen3.gender_rate", -2),
                intent.getIntExtra("pse.gen3.ability_id", 0),
                intent.getIntExtra("pse.gen3.ability_number", 0)
            )
            val converted = Gen3ToLegendsArceusPa8.review(
                source, LegendsArceusTrainerReadOnly.read(destination), metadata
            )
            return converted.nativeRecord to converted.effects
        }
        if (entry.extension.equals("pk4", true)) {
            val metadata = Gen1ToSwordShieldMetadata(
                intent.getIntExtra("pse.gen4.friendship", -1),
                intent.getIntExtra("pse.gen4.gender_rate", -2),
                intent.getIntExtra("pse.gen4.ability_id", 0),
                intent.getIntExtra("pse.gen4.ability_number", 0)
            )
            val converted = Gen4ToLegendsArceusPa8.review(
                source, LegendsArceusTrainerReadOnly.read(destination), metadata
            )
            return converted.nativeRecord to converted.effects
        }
        if (entry.extension.equals("pk5", true)) {
            val metadata = Gen1ToSwordShieldMetadata(
                intent.getIntExtra("pse.gen5.friendship", -1),
                intent.getIntExtra("pse.gen5.gender_rate", -2),
                intent.getIntExtra("pse.gen5.ability_id", 0),
                intent.getIntExtra("pse.gen5.ability_number", 0)
            )
            val converted = Gen5ToLegendsArceusPa8.review(
                source, LegendsArceusTrainerReadOnly.read(destination), metadata
            )
            return converted.nativeRecord to converted.effects
        }
        if (entry.extension.equals("pk6", true)) {
            val metadata = Gen1ToSwordShieldMetadata(
                intent.getIntExtra("pse.gen6.friendship", -1),
                intent.getIntExtra("pse.gen6.gender_rate", -2),
                intent.getIntExtra("pse.gen6.ability_id", 0),
                intent.getIntExtra("pse.gen6.ability_number", 0)
            )
            val converted = Gen6ToLegendsArceusPa8.review(
                source, LegendsArceusTrainerReadOnly.read(destination), metadata
            )
            return converted.nativeRecord to converted.effects
        }
        if (entry.extension.equals("pb7", true)) {
            val hash = LegendsArceusPseBankRestoreEditing.sha256(source)
            require(entry.name == "switch_lgpe_${hash}.pb7") {
                "The PSE Bank filename no longer matches its native PB7 bytes."
            }
            val metadata = Gen1ToSwordShieldMetadata(
                intent.getIntExtra("pse.lets_go.friendship", -1),
                intent.getIntExtra("pse.lets_go.gender_rate", -2),
                intent.getIntExtra("pse.lets_go.ability_id", 0),
                intent.getIntExtra("pse.lets_go.ability_number", 0)
            )
            val converted = LetsGoToLegendsArceusPa8.review(
                source, LegendsArceusTrainerReadOnly.read(destination), metadata
            )
            return converted.nativeRecord to converted.effects
        }
        if (entry.extension.equals("pk7", true)) {
            val metadata = Gen1ToSwordShieldMetadata(
                intent.getIntExtra("pse.gen7.friendship", -1),
                intent.getIntExtra("pse.gen7.gender_rate", -2),
                intent.getIntExtra("pse.gen7.ability_id", 0),
                intent.getIntExtra("pse.gen7.ability_number", 0)
            )
            val converted = Gen7ToLegendsArceusPa8.review(
                source, LegendsArceusTrainerReadOnly.read(destination), metadata
            )
            return converted.nativeRecord to converted.effects
        }
        val hash = LegendsArceusPseBankRestoreEditing.sha256(source)
        if (entry.extension.equals("pk8", true)) {
            require(entry.name == "switch_swsh_${hash}.pk8") {
                "The PSE Bank filename no longer matches its native PK8 bytes."
            }
            val converted = SwordShieldToLegendsArceusPa8.review(source)
            return converted.nativeRecord to converted.effects
        }
        if (entry.extension.equals("pb8", true)) {
            require(entry.name == "switch_bdsp_${hash}.pb8") {
                "The PSE Bank filename no longer matches its native PB8 bytes."
            }
            val converted = BdspToLegendsArceusPa8.review(source)
            return converted.nativeRecord to converted.effects
        }
        if (entry.extension.equals("pk9", true)) {
            require(entry.name == "switch_sv_${hash}.pk9") {
                "The PSE Bank filename no longer matches its native PK9 bytes."
            }
            val converted = ScarletVioletToLegendsArceusPa8.review(source)
            return converted.nativeRecord to converted.effects
        }
        if (entry.extension.equals("pa9", true)) {
            require(entry.name == "switch_za_${hash}.pa9") {
                "The PSE Bank filename no longer matches its native PA9 bytes."
            }
            val converted = LegendsZaToLegendsArceusPa8.review(source)
            return converted.nativeRecord to converted.effects
        }
        require(entry.name == "switch_pla_${hash}.pa8") {
            "The PSE Bank filename no longer matches its native record bytes."
        }
        LegendsArceusPseBankRestoreEditing.inspectBankRecord(source)
        return source to emptyList()
    }

    private fun readBankRecord(): ByteArray =
        prepareBankRecord(readBankSource(), readSource()).first

    private fun showReview(
        plan: LegendsArceusPseBankRestoreCopyPlan,
        availableDestinationCount: Int
    ) {
        if (busy || plan !== readyPlan) return
        setBusy(true)
        var dispatched = false
        val p = plan.pokemon
        val sourceFormat = when {
            bankEntryName.orEmpty().endsWith(".pse1", true) -> "Generation 1 PSE1"
            bankEntryName.orEmpty().endsWith(".pse2", true) -> "Generation 2 PSE2"
            bankEntryName.orEmpty().endsWith(".pk3", true) -> "Generation 3 PK3"
            bankEntryName.orEmpty().endsWith(".pk4", true) -> "Generation 4 PK4"
            bankEntryName.orEmpty().endsWith(".pk5", true) -> "Generation 5 PK5"
            bankEntryName.orEmpty().endsWith(".pk6", true) -> "Generation 6 PK6"
            bankEntryName.orEmpty().endsWith(".pk7", true) -> "Generation 7 PK7"
            bankEntryName.orEmpty().endsWith(".pb7", true) -> "Let's Go PB7"
            bankEntryName.orEmpty().endsWith(".pk8", true) -> "Sword/Shield PK8"
            bankEntryName.orEmpty().endsWith(".pb8", true) -> "BDSP PB8"
            bankEntryName.orEmpty().endsWith(".pk9", true) -> "Scarlet/Violet PK9"
            bankEntryName.orEmpty().endsWith(".pa9", true) -> "Legends: Z-A PA9"
            else -> "Legends: Arceus PA8"
        }
        val destinationZeroBased = plan.position - 1
        val destinationGrid = "row ${destinationZeroBased / 6 + 1}, column ${destinationZeroBased % 6 + 1}"
        val moves = p.moves.filter { it.id != 0 }.joinToString { "#${it.id} (PP ${it.pp})" }.ifBlank { "None" }
        val formatNote = if (plan.partyTailBytes == 0) {
            "The complete 360-byte stored PA8 is written unchanged."
        } else {
            "This Bank entry includes a ${plan.partyTailBytes}-byte party-only tail with no pasture equivalent. " +
                "Its exact 360-byte stored core is written; the unchanged complete entry remains in PSE Bank."
        }
        val effects = if (conversionEffects.isEmpty()) "" else
            "\n\nExplicit PSE conversion Legalise effects\n• " + conversionEffects.joinToString("\n• ")
        val dexScope = when {
            plan.addedObtainedRegistration ->
                " The same reviewed transaction sets this species' native Hisui NumObtained word to 1 at " +
                    "0x${plan.dexAbsoluteOffset!!.toString(16).uppercase()}; research rate, task counters, " +
                    "report flags, form statistics, global progression, and every unrelated Pokédex record remain exact."
            registerConvertedObtained ->
                " This species already has a native Hisui obtained count, so the reviewed transaction retains it exactly."
            else -> ""
        }
        AlertDialog.Builder(this).setTitle(
            if (conversionEffects.isEmpty()) "Restore this Bank Pokémon to a new copy?"
            else "Legalise the converted record and restore to a new copy?"
        )
            .setMessage(
                "${LegendsArceusSpeciesNames.name(p.species)} (#${p.species}) • Form ${p.form} • EXP ${p.experience}\n" +
                    "Nickname: ${p.nickname.ifBlank { "None" }} • Shiny: ${if (p.shiny) "Yes" else "No"}\n" +
                    "OT ${p.originalTrainer} • TID ${p.tid} / SID ${p.sid}\nMoves: $moves\n\n" +
                    "Source Bank format: $sourceFormat\nDestination native format: Legends: Arceus PA8\n" +
                    "Verified empty pasture destinations before restore: $availableDestinationCount\n" +
                    "Verified empty pasture destinations after restore: ${availableDestinationCount - 1}\n" +
                    "Source save SHA-256: ${plan.sourceSha256}\n" +
                    "Source Bank SHA-256: ${expectedBankSourceHash.orEmpty()}\n" +
                    "Prepared native PA8 SHA-256: ${plan.bankSha256}\n" +
                    "Expected new copy SHA-256: ${plan.editedSha256}\n" +
                    "Destination: native Pasture ${plan.pasture} of ${LegendsArceusPseBankRestoreEditing.PASTURE_COUNT}, slot ${plan.position} of ${LegendsArceusPseBankRestoreEditing.SLOTS_PER_PASTURE} • $destinationGrid\n" +
                    "$formatNote\n\n" +
                    "Allowed native byte scope: one previously empty 360-byte PA8 pasture slot at 0x${plan.absoluteOffset.toString(16).uppercase()}, " +
                    "the reviewed native Hisui obtained word when required, and the native SHA-256 footer. Every existing pasture slot, all party data, and all unrelated bytes remain exact." +
                    dexScope + " PSE verifies the unchanged source and Bank entry, retains a verified recovery backup, reopens the persisted copy, and removes a failed copy when possible. " +
                    "The Bank entry remains available. Choose a NEW empty document." + effects
            )
            .setNegativeButton("Cancel", null)
            .setOnDismissListener { if (!dispatched) setBusy(false) }
            .setPositiveButton("Choose new copy") { _, _ ->
                if (!dispatched && !isFinishing && !isDestroyed) {
                    dispatched = true
                    pendingPlan = plan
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
                        setBusy(false)
                        status.text = failure.message ?: "The save picker could not be opened. Nothing was written."
                    }
                }
            }.show()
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

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != createCopyRequest) return
        val plan = pendingPlan
        pendingPlan = null
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null || plan == null) {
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
        status.text = "Saving and verifying a new copy…"
        worker.execute {
            var backupName: String? = null
            val result = runCatching {
                plan.saveNewCopy(
                    readSource = { readSource() },
                    readBankRecord = { readBankRecord() },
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
                val destinationZeroBased = plan.position - 1
                val destinationGrid = "row ${destinationZeroBased / 6 + 1}, column ${destinationZeroBased % 6 + 1}"
                verifiedCopy = result.getOrNull()?.let { uri to plan.editedSha256 }
                inspectCopy.text = if (verifiedCopy != null) {
                    "Inspect verified copy: Pasture ${plan.pasture} of ${LegendsArceusPseBankRestoreEditing.PASTURE_COUNT}, slot ${plan.position} of ${LegendsArceusPseBankRestoreEditing.SLOTS_PER_PASTURE} • $destinationGrid"
                } else {
                    "Inspect verified copy"
                }
                inspectCopy.visibility = if (verifiedCopy != null) android.view.View.VISIBLE else android.view.View.GONE
                status.text = result.fold(
                    onSuccess = {
                        (if (conversionEffects.isEmpty()) "PSE Bank restore saved and reopened successfully.\n"
                        else "PSE conversion saved and reopened successfully.\n") +
                            "Pasture ${plan.pasture} of ${LegendsArceusPseBankRestoreEditing.PASTURE_COUNT}, slot ${plan.position} of ${LegendsArceusPseBankRestoreEditing.SLOTS_PER_PASTURE} • $destinationGrid • SHA-256: ${plan.editedSha256}\n" +
                            "Recovery backup: $backupName\nOriginal source and Bank entry unchanged."
                    },
                    onFailure = {
                        (it.message ?: "The PSE Bank restore copy could not be verified.") +
                            "\nRecovery backup: ${backupName ?: "not created"}"
                    }
                )
                readyPlan = null
                readyDestinations = emptyList()
                review.text = "Choose destination & review"
                firstEmpty.text = "Review first empty slot"
                setBusy(false)
            }
        }
    }

    @Deprecated("Legacy Activity back callback")
    override fun onBackPressed() { if (!busy) super.onBackPressed() }
    override fun onDestroy() { pendingPlan = null; worker.shutdown(); super.onDestroy() }
}
