package com.example.pokemonsavemanager

import android.app.Activity
import android.app.AlertDialog
import java.io.File
import java.math.BigInteger
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

internal data class Gen1BankBatchItem(
    val bankFile: File,
    val bankBytes: ByteArray,
    val source: MainActivity.Gen1Pokemon,
    val sourceBinding: PseBankSourceBinding
)

internal fun loadBoundGen1BankBatch(
    chosen: List<File>,
    bankRoot: File,
    parse: (ByteArray) -> MainActivity.Gen1Pokemon?
): List<Gen1BankBatchItem> {
    require(bankRoot.absoluteFile == bankRoot.canonicalFile && bankRoot.isDirectory)
    return chosen.map { bankFile ->
        require(
            bankFile.absoluteFile == bankFile.canonicalFile &&
                bankFile.parentFile == bankRoot &&
                bankFile.isFile &&
                bankFile.extension.equals("pse1", true)
        )
        val sourceBinding = requireNotNull(PseBankSourceBinding.capture(bankFile))
        val bankBytes = bankFile.readBytes()
        require(sourceBinding.matches(bankBytes, true))
        val source = parse(bankBytes) ?: error("A selected Gen 1 Bank record is invalid.")
        Gen1BankBatchItem(bankFile, bankBytes, source, sourceBinding)
    }.also { items ->
        require(items.map { it.bankFile.canonicalPath }.distinct().size == items.size)
    }
}

internal data class Gen2BankBatchItem(
    val bankFile: File,
    val bankBytes: ByteArray,
    val source: MainActivity.Gen2Pokemon,
    val sourceBinding: PseBankSourceBinding
)

internal fun loadBoundGen2BankBatch(
    chosen: List<File>,
    bankRoot: File,
    parse: (ByteArray) -> MainActivity.Gen2Pokemon?
): List<Gen2BankBatchItem> {
    require(bankRoot.absoluteFile == bankRoot.canonicalFile && bankRoot.isDirectory)
    return chosen.map { bankFile ->
        require(
            bankFile.absoluteFile == bankFile.canonicalFile &&
                bankFile.parentFile == bankRoot &&
                bankFile.isFile &&
                bankFile.extension.equals("pse2", true)
        )
        val sourceBinding = requireNotNull(PseBankSourceBinding.capture(bankFile))
        val bankBytes = bankFile.readBytes()
        require(sourceBinding.matches(bankBytes, true))
        val source = parse(bankBytes) ?: error("A selected Gen 2 Bank record is invalid.")
        Gen2BankBatchItem(bankFile, bankBytes, source, sourceBinding)
    }.also { items ->
        require(items.map { it.bankFile.canonicalPath }.distinct().size == items.size)
    }
}

internal fun runSelectedGen2BankBatchReview(
    activity: Activity,
    chosen: List<File>,
    copyOnly: Boolean,
    file: File,
    bound: () -> Boolean,
    bankDirectory: () -> File,
    parse: (ByteArray) -> MainActivity.Gen2Pokemon?,
    destinationValid: (ByteArray) -> Boolean,
    availableTargets: (ByteArray) -> List<Pair<Int,Int>>,
    targetLabel: (Int,Int,ByteArray) -> String,
    showFailure: (String,String) -> Unit,
    onSubmit: (List<Gen2BankBatchItem>,ByteArray,Int) -> Unit
) {
    val action=if(copyOnly) "Copy" else "Move"
    val operation=if(copyOnly) "copy" else "withdrawal"
    if(chosen.isEmpty())return showFailure("$action selected","Select one or more Gen 2 Bank Pokémon first.")
    if(chosen.map{it.absolutePath}.distinct().size!=chosen.size)return showFailure(
        "$action selected","The selection contains the same Gen 2 Bank entry more than once. Nothing was changed."
    )
    val reviewed=runCatching{file.readBytes()}.getOrNull()
        ?:return showFailure("$action selected","The Gen 2 destination could not be read.")
    if(!bound()||!destinationValid(reviewed))return showFailure(
        "$action selected","The Gen 2 destination identity or checksum is invalid. Nothing was changed."
    )
    val selected=try{loadBoundGen2BankBatch(chosen,bankDirectory(),parse)}catch(error:Exception){
        return showFailure("$action selected",(error.message?:"A selected Gen 2 Bank record could not be read.")+" Nothing was changed.")
    }
    val targets=availableTargets(reviewed).filter{it.second>=selected.size}
    if(targets.isEmpty())return showFailure(
        "$action selected","No Gen 2 PC box has enough reported free slots for the complete selection. Nothing was changed."
    )
    var consumed=false
    AlertDialog.Builder(activity).setTitle("$action ${selected.size} Pokémon to which box?")
        .setMessage("PSE will revalidate every selected Bank record and the complete destination, place the batch in order, register Seen and Owned status, and verify exact persistence"+
            if(copyOnly)" while keeping every Bank original unchanged." else ", then remove Bank records last.")
        .setItems(targets.map{targetLabel(it.first,it.second,reviewed)}.toTypedArray()){_,which->
            if(consumed||which !in targets.indices){
                consumed=true
                showFailure("$action selected","This destination choice was already handled or is invalid. Reopen the Bank selection. Nothing was changed.")
                return@setItems
            }
            consumed=true
            val(box,emptyCount)=targets[which]
            val firstSlot=20-emptyCount
            val placements=selected.indices.joinToString("\n"){index->
                "${index+1}. ${selected[index].source.nickname.ifBlank{"Pokemon #${selected[index].source.species}"}} -> Box $box of 14, Slot ${firstSlot+index+1} of 20"
            }
            val review="Final native Gen 2 batch $operation review\n\n$placements\n\n"+
                "No Pokemon conversion or Legalise change is performed. Every exact preserved PSE2 record is restored in selection order with all represented native Generation 2 fields unchanged; existing destination records remain unchanged. Only the listed box records, required Seen/Owned registration and primary checksum may change.\n\n"+
                if(copyOnly) "PSE retains exact destination recovery data, reopens every persisted record and keeps every selected Bank record byte-for-byte unchanged. Cancel leaves both sides unchanged. This is a PSE Bank copy, not an official trade, Time Capsule or Pokemon Bank transaction, legality certification or verified provenance."
                else "PSE retains exact destination and per-record Bank recovery data, reopens every persisted record, then removes each Bank record last. Cancel leaves the destination and all selected Bank records byte-for-byte unchanged. This is a PSE Bank withdrawal, not an official trade, Time Capsule or Pokemon Bank transaction, legality certification or verified provenance."
            var submitted=false
            AlertDialog.Builder(activity).setTitle("Review ${selected.size} exact Gen 2 ${if(copyOnly)"copies" else "withdrawals"}")
                .setMessage(review).setNegativeButton("Cancel",null).setPositiveButton("$action exact PSE2 selection"){_,_->
                    if(submitted){
                        showFailure("Gen 2 Bank batch $operation","This exact destination review was already submitted. Reopen PSE Bank. Nothing was changed.")
                        return@setPositiveButton
                    }
                    submitted=true
                    val current=runCatching{file.readBytes()}.getOrNull()
                    val refreshed=current?.let{availableTargets(it).firstOrNull{target->target.first==box}}
                    val unchanged=current!=null&&current.contentEquals(reviewed)&&destinationValid(current)&&bound()&&
                        refreshed==(box to emptyCount)&&selected.all{item->runCatching{
                            item.sourceBinding.matches(item.bankBytes,true)&&item.bankFile.readBytes().contentEquals(item.bankBytes)
                        }.getOrDefault(false)}
                    if(!unchanged)return@setPositiveButton showFailure(
                        "Gen 2 Bank batch $operation","The destination identity, selected Bank records or reviewed native slots changed. Nothing was changed."
                    )
                    onSubmit(selected,reviewed,box)
                }.show()
        }.setNegativeButton("Cancel"){_,_->consumed=true}.setOnCancelListener{consumed=true}.show()
}

internal fun sameGen1ToGen5BatchPk5(
    a: MainActivity.PokemonEntry,
    b: MainActivity.PokemonEntry
): Boolean =
    a.checksumValid && b.checksumValid &&
        a.pid == b.pid &&
        a.species == b.species &&
        a.tid == b.tid &&
        a.sid == b.sid &&
        a.nickname == b.nickname &&
        a.otName == b.otName &&
        a.experience == b.experience &&
        a.ability == b.ability &&
        a.abilityNumber == b.abilityNumber &&
        a.nature == b.nature &&
        a.gender == b.gender &&
        a.shiny == b.shiny &&
        a.originGame == b.originGame &&
        a.ball == b.ball &&
        a.metLevel == b.metLevel &&
        a.language == b.language &&
        a.moves.contentEquals(b.moves) &&
        a.movePP.contentEquals(b.movePP) &&
        a.evs.contentEquals(b.evs) &&
        a.ivs.contentEquals(b.ivs)

internal fun sameGen4ToGen5Pk5(a:MainActivity.PokemonEntry,b:MainActivity.PokemonEntry):Boolean=
        a.checksumValid&&b.checksumValid&&!a.isEgg&&!b.isEgg&&a.pid==b.pid&&a.species==b.species&&
            a.tid==b.tid&&a.sid==b.sid&&a.nickname==b.nickname&&a.isNicknamed==b.isNicknamed&&
            a.otName==b.otName&&a.experience==b.experience&&a.ability==b.ability&&
            a.abilityNumber==b.abilityNumber&&a.nature==b.nature&&a.gender==b.gender&&a.form==b.form&&
            a.fatefulEncounter==b.fatefulEncounter&&a.shiny==b.shiny&&a.heldItem==b.heldItem&&
            a.friendship==b.friendship&&a.markingValue==b.markingValue&&a.language==b.language&&
            a.moves.contentEquals(b.moves)&&a.movePP.contentEquals(b.movePP)&&
            a.evs.contentEquals(b.evs)&&a.ivs.contentEquals(b.ivs)&&a.ball==b.ball&&
            a.metLevel==b.metLevel&&a.otGender==b.otGender&&a.originGame==b.originGame&&
            a.metYear==b.metYear&&a.metMonth==b.metMonth&&a.metDay==b.metDay

internal fun sameGen5ToGen6Pk6(a:MainActivity.PokemonEntry,b:MainActivity.PokemonEntry):Boolean=
        a.checksumValid&&b.checksumValid&&!a.isEgg&&!b.isEgg&&a.species==b.species&&a.pid==b.pid&&a.tid==b.tid&&a.sid==b.sid&&a.nickname==b.nickname&&a.isNicknamed==b.isNicknamed&&a.otName==b.otName&&a.experience==b.experience&&a.ability==b.ability&&a.abilityNumber==b.abilityNumber&&a.nature==b.nature&&a.gender==b.gender&&a.form==b.form&&a.shiny==b.shiny&&a.fatefulEncounter==b.fatefulEncounter&&a.heldItem==b.heldItem&&a.friendship==b.friendship&&a.currentHandler==b.currentHandler&&a.markingValue==b.markingValue&&a.moves.contentEquals(b.moves)&&a.movePP.contentEquals(b.movePP)&&a.evs.contentEquals(b.evs)&&a.ivs.contentEquals(b.ivs)&&a.pokerusDays==b.pokerusDays&&a.pokerusStrain==b.pokerusStrain&&a.relearnMoves.contentEquals(b.relearnMoves)&&a.eggLocation==b.eggLocation&&a.metLocation==b.metLocation&&a.ball==b.ball&&a.metLevel==b.metLevel&&a.otGender==b.otGender&&a.originGame==b.originGame&&a.language==b.language&&a.eggYear==b.eggYear&&a.eggMonth==b.eggMonth&&a.eggDay==b.eggDay&&a.metYear==b.metYear&&a.metMonth==b.metMonth&&a.metDay==b.metDay

internal fun sameGen6ToGen5Pk5(a:MainActivity.PokemonEntry,b:MainActivity.PokemonEntry):Boolean=
        a.checksumValid&&b.checksumValid&&!a.isEgg&&!b.isEgg&&a.species==b.species&&a.pid==b.pid&&a.tid==b.tid&&a.sid==b.sid&&a.nickname==b.nickname&&a.isNicknamed==b.isNicknamed&&a.otName==b.otName&&a.experience==b.experience&&a.ability==b.ability&&a.abilityNumber==b.abilityNumber&&a.nature==b.nature&&a.gender==b.gender&&a.form==b.form&&a.shiny==b.shiny&&a.fatefulEncounter==b.fatefulEncounter&&a.heldItem==b.heldItem&&a.friendship==b.friendship&&a.markingValue==b.markingValue&&a.moves.contentEquals(b.moves)&&a.movePP.contentEquals(b.movePP)&&a.evs.contentEquals(b.evs)&&a.ivs.contentEquals(b.ivs)&&a.pokerusDays==b.pokerusDays&&a.pokerusStrain==b.pokerusStrain&&a.eggLocation==b.eggLocation&&a.metLocation==b.metLocation&&a.ball==b.ball&&a.metLevel==b.metLevel&&a.otGender==b.otGender&&a.originGame==b.originGame&&a.language==b.language&&a.eggYear==b.eggYear&&a.eggMonth==b.eggMonth&&a.eggDay==b.eggDay&&a.metYear==b.metYear&&a.metMonth==b.metMonth&&a.metDay==b.metDay

internal fun sameGen6ToGen7Pk7(a:MainActivity.PokemonEntry,b:MainActivity.PokemonEntry):Boolean=
        a.checksumValid&&b.checksumValid&&!a.isEgg&&!b.isEgg&&a.species==b.species&&a.nickname==b.nickname&&a.isNicknamed==b.isNicknamed&&a.heldItem==b.heldItem&&a.tid==b.tid&&a.sid==b.sid&&a.experience==b.experience&&a.ability==b.ability&&a.abilityNumber==b.abilityNumber&&a.pid==b.pid&&a.nature==b.nature&&a.gender==b.gender&&a.form==b.form&&a.evs.contentEquals(b.evs)&&a.moves.contentEquals(b.moves)&&a.movePP.contentEquals(b.movePP)&&a.ivs.contentEquals(b.ivs)&&a.otName==b.otName&&a.friendship==b.friendship&&a.currentHandler==b.currentHandler&&a.pokerusDays==b.pokerusDays&&a.pokerusStrain==b.pokerusStrain&&a.shiny==b.shiny&&a.language==b.language&&a.fatefulEncounter==b.fatefulEncounter&&a.relearnMoves.contentEquals(b.relearnMoves)&&a.eggLocation==b.eggLocation&&a.metLocation==b.metLocation&&a.ball==b.ball&&a.metLevel==b.metLevel&&a.otGender==b.otGender&&a.originGame==b.originGame&&a.country==b.country&&a.region==b.region&&a.consoleRegion==b.consoleRegion&&a.eggYear==b.eggYear&&a.eggMonth==b.eggMonth&&a.eggDay==b.eggDay&&a.metYear==b.metYear&&a.metMonth==b.metMonth&&a.metDay==b.metDay&&a.hyperTrainFlags==b.hyperTrainFlags

internal fun sameGen5ToGen4Pk4(a:MainActivity.PokemonEntry,b:MainActivity.PokemonEntry):Boolean=
        a.checksumValid&&b.checksumValid&&!a.isEgg&&!b.isEgg&&a.pid==b.pid&&a.species==b.species&&a.tid==b.tid&&a.sid==b.sid&&
            a.nickname==b.nickname&&a.isNicknamed==b.isNicknamed&&a.otName==b.otName&&a.experience==b.experience&&
            a.ability==b.ability&&a.abilityNumber==b.abilityNumber&&a.nature==b.nature&&a.gender==b.gender&&a.form==b.form&&
            a.fatefulEncounter==b.fatefulEncounter&&a.shiny==b.shiny&&a.heldItem==b.heldItem&&a.friendship==b.friendship&&
            a.markingValue==b.markingValue&&a.language==b.language&&a.moves.contentEquals(b.moves)&&a.movePP.contentEquals(b.movePP)&&
            a.evs.contentEquals(b.evs)&&a.ivs.contentEquals(b.ivs)&&a.pokerusDays==b.pokerusDays&&a.pokerusStrain==b.pokerusStrain&&
            a.eggLocation==b.eggLocation&&a.metLocation==b.metLocation&&a.ball==b.ball&&a.metLevel==b.metLevel&&
            a.otGender==b.otGender&&a.originGame==b.originGame&&a.eggYear==b.eggYear&&a.eggMonth==b.eggMonth&&a.eggDay==b.eggDay&&
            a.metYear==b.metYear&&a.metMonth==b.metMonth&&a.metDay==b.metDay

internal fun sameGen3ToGen4Pk4(a:MainActivity.PokemonEntry,b:MainActivity.PokemonEntry):Boolean=
        a.checksumValid&&b.checksumValid&&a.pid==b.pid&&a.species==b.species&&a.tid==b.tid&&a.sid==b.sid&&
            a.nickname==b.nickname&&a.isNicknamed==b.isNicknamed&&a.otName==b.otName&&
            a.experience==b.experience&&a.ability==b.ability&&a.abilityNumber==b.abilityNumber&&
            a.nature==b.nature&&a.gender==b.gender&&a.shiny==b.shiny&&a.heldItem==b.heldItem&&
            a.friendship==b.friendship&&a.language==b.language&&a.markingValue==b.markingValue&&
            a.pokerusDays==b.pokerusDays&&a.pokerusStrain==b.pokerusStrain&&a.isEgg==b.isEgg&&
            a.eggLocation==b.eggLocation&&a.metLocation==b.metLocation&&a.ball==b.ball&&
            a.metLevel==b.metLevel&&a.otGender==b.otGender&&a.originGame==b.originGame&&
            a.metYear==b.metYear&&a.metMonth==b.metMonth&&a.metDay==b.metDay&&
            a.moves.contentEquals(b.moves)&&a.movePP.contentEquals(b.movePP)&&
            a.evs.contentEquals(b.evs)&&a.ivs.contentEquals(b.ivs)

internal fun sameGen2ToGen4Pk4(a:MainActivity.PokemonEntry,b:MainActivity.PokemonEntry):Boolean =
        a.checksumValid&&b.checksumValid&&a.pid==b.pid&&a.species==b.species&&a.tid==b.tid&&a.sid==b.sid&&a.nickname==b.nickname&&a.otName==b.otName&&a.experience==b.experience&&a.ability==b.ability&&a.abilityNumber==b.abilityNumber&&a.nature==b.nature&&a.gender==b.gender&&a.shiny==b.shiny&&a.originGame==b.originGame&&a.ball==b.ball&&a.metLevel==b.metLevel&&a.language==b.language&&a.heldItem==b.heldItem&&a.friendship==b.friendship&&a.pokerusDays==b.pokerusDays&&a.pokerusStrain==b.pokerusStrain&&!a.isEgg&&!b.isEgg&&a.moves.contentEquals(b.moves)&&a.movePP.contentEquals(b.movePP)&&a.evs.contentEquals(b.evs)&&a.ivs.contentEquals(b.ivs)

internal fun sameGen2ToGen5Pk5(a:MainActivity.PokemonEntry,b:MainActivity.PokemonEntry):Boolean =
        a.checksumValid&&b.checksumValid&&!a.isEgg&&!b.isEgg&&a.pid==b.pid&&a.species==b.species&&a.tid==b.tid&&a.sid==b.sid&&a.nickname==b.nickname&&a.otName==b.otName&&a.experience==b.experience&&a.heldItem==b.heldItem&&a.ability==b.ability&&a.abilityNumber==b.abilityNumber&&a.gender==b.gender&&a.nature==b.nature&&a.shiny==b.shiny&&a.friendship==b.friendship&&a.pokerusDays==b.pokerusDays&&a.pokerusStrain==b.pokerusStrain&&a.ball==b.ball&&a.metLevel==b.metLevel&&a.otGender==b.otGender&&a.originGame==b.originGame&&a.moves.contentEquals(b.moves)&&a.movePP.contentEquals(b.movePP)&&a.ivs.contentEquals(b.ivs)&&a.evs.contentEquals(b.evs)

internal fun sameGen1ToGen6BatchPk6(
    a: MainActivity.PokemonEntry,
    b: MainActivity.PokemonEntry
): Boolean =a.checksumValid&&b.checksumValid&&a.pid==b.pid&&a.species==b.species&&a.tid==b.tid&&a.sid==b.sid&&a.nickname==b.nickname&&a.isNicknamed==b.isNicknamed&&a.otName==b.otName&&a.experience==b.experience&&a.ability==b.ability&&a.abilityNumber==b.abilityNumber&&a.nature==b.nature&&a.gender==b.gender&&a.shiny==b.shiny&&a.originGame==b.originGame&&a.metLocation==b.metLocation&&a.ball==b.ball&&a.metLevel==b.metLevel&&a.language==b.language&&a.moves.contentEquals(b.moves)&&a.movePP.contentEquals(b.movePP)&&a.evs.contentEquals(b.evs)&&a.ivs.contentEquals(b.ivs)

internal fun gen1ItemName(id:Int):String {
        // Gen 1 machine item IDs: HM01-HM05 = 0xC4-0xC8 (196-200),
        // TM01-TM50 = 0xC9-0xFA (201-250).
        if(id in 196..200) return "HM%02d".format(id - 195)
        if(id in 201..250) return "TM%02d".format(id - 200)
        return when(id){
        1->"Master Ball";2->"Ultra Ball";3->"Great Ball";4->"Poké Ball";5->"Town Map";6->"Bicycle";7->"?????";8->"Safari Ball";9->"Pokédex";10->"Moon Stone";11->"Antidote";12->"Burn Heal";13->"Ice Heal";14->"Awakening";15->"Parlyz Heal";16->"Full Restore";17->"Max Potion";18->"Hyper Potion";19->"Super Potion";20->"Potion";21->"BoulderBadge";22->"CascadeBadge";23->"ThunderBadge";24->"RainbowBadge";25->"SoulBadge";26->"MarshBadge";27->"VolcanoBadge";28->"EarthBadge";29->"Escape Rope";30->"Repel";31->"Old Amber";32->"Fire Stone";33->"Thunderstone";34->"Water Stone";35->"HP Up";36->"Protein";37->"Iron";38->"Carbos";39->"Calcium";40->"Rare Candy";41->"Dome Fossil";42->"Helix Fossil";43->"Secret Key";44->"?????";45->"Bike Voucher";46->"X Accuracy";47->"Leaf Stone";48->"Card Key";49->"Nugget";50->"PP Up";51->"Poké Doll";52->"Full Heal";53->"Revive";54->"Max Revive";55->"Guard Spec.";56->"Super Repel";57->"Max Repel";58->"Dire Hit";59->"Coin";60->"Fresh Water";61->"Soda Pop";62->"Lemonade";63->"S.S. Ticket";64->"Gold Teeth";65->"X Attack";66->"X Defend";67->"X Speed";68->"X Special";69->"Coin Case";70->"Oak's Parcel";71->"Itemfinder";72->"Silph Scope";73->"Poké Flute";74->"Lift Key";75->"Exp. All";76->"Old Rod";77->"Good Rod";78->"Super Rod";79->"PP Up";80->"Ether";81->"Max Ether";82->"Elixer";83->"Max Elixer";else->"Item #$id"}
    }

internal fun sameGen4ToGen3Pk3(a:MainActivity.PokemonEntry,b:MainActivity.PokemonEntry):Boolean=
        a.checksumValid&&b.checksumValid&&a.pid==b.pid&&a.species==b.species&&a.tid==b.tid&&a.sid==b.sid&&a.nickname==b.nickname&&a.otName==b.otName&&a.experience==b.experience&&a.nature==b.nature&&a.shiny==b.shiny&&a.originGame==b.originGame&&a.ball==b.ball&&a.metLevel==b.metLevel&&a.metLocation==b.metLocation&&a.language==b.language&&a.markingValue==b.markingValue&&a.abilityNumber==b.abilityNumber&&a.heldItem==b.heldItem&&a.friendship==b.friendship&&a.pokerusDays==b.pokerusDays&&a.pokerusStrain==b.pokerusStrain&&a.moves.contentEquals(b.moves)&&a.movePP.contentEquals(b.movePP)&&a.evs.contentEquals(b.evs)&&a.ivs.contentEquals(b.ivs)

internal fun sameGen2ToGen3Pk3(a:MainActivity.PokemonEntry,b:MainActivity.PokemonEntry):Boolean = a.checksumValid&&b.checksumValid&&a.pid==b.pid&&a.species==b.species&&a.tid==b.tid&&a.sid==b.sid&&a.nickname==b.nickname&&a.otName==b.otName&&a.experience==b.experience&&a.nature==b.nature&&a.shiny==b.shiny&&a.abilityNumber==b.abilityNumber&&a.originGame==b.originGame&&a.ball==b.ball&&a.metLevel==b.metLevel&&a.metLocation==b.metLocation&&a.otGender==b.otGender&&a.language==b.language&&a.heldItem==b.heldItem&&a.friendship==b.friendship&&a.pokerusDays==b.pokerusDays&&a.pokerusStrain==b.pokerusStrain&&a.isEgg==b.isEgg&&a.moves.contentEquals(b.moves)&&a.movePP.contentEquals(b.movePP)&&a.evs.contentEquals(b.evs)&&a.ivs.contentEquals(b.ivs)

internal fun sameReviewedPokemonEntry(a: MainActivity.PokemonEntry, b: MainActivity.PokemonEntry): Boolean =
        a.copy(evs=b.evs,moves=b.moves,movePP=b.movePP,ivs=b.ivs,relearnMoves=b.relearnMoves)==b&&
            a.evs.contentEquals(b.evs)&&a.moves.contentEquals(b.moves)&&a.movePP.contentEquals(b.movePP)&&
            a.ivs.contentEquals(b.ivs)&&a.relearnMoves.contentEquals(b.relearnMoves)

internal fun pokemonGenderName(id: Int): String = when (id) {
        0 -> "Male"
        1 -> "Female"
        2 -> "Genderless"
        else -> "Unknown ($id)"
    }

internal fun abilitySlotName(value: Int): String = when (value) {
        1 -> "Ability 1"
        2 -> "Ability 2"
        4 -> "Hidden Ability"
        else -> "Unknown ($value)"
    }

internal fun gen5OriginGameName(value: Int): String = when (value) {
        20 -> "Pokémon White (#20)"
        21 -> "Pokémon Black (#21)"
        22 -> "Pokémon White 2 (#22)"
        23 -> "Pokémon Black 2 (#23)"
        7 -> "Pokémon HeartGold (#7)"
        8 -> "Pokémon SoulSilver (#8)"
        10 -> "Pokémon Diamond (#10)"
        11 -> "Pokémon Pearl (#11)"
        12 -> "Pokémon Platinum (#12)"
        1 -> "Pokémon Sapphire (#1)"
        2 -> "Pokémon Ruby (#2)"
        3 -> "Pokémon Emerald (#3)"
        4 -> "Pokémon FireRed (#4)"
        5 -> "Pokémon LeafGreen (#5)"
        else -> if (value == 0) "Unknown" else "Game #$value"
    }

internal fun gen3OriginGameName(value: Int): String = when (value) {
        1 -> "Pokémon Sapphire (#1)"
        2 -> "Pokémon Ruby (#2)"
        3 -> "Pokémon Emerald (#3)"
        4 -> "Pokémon FireRed (#4)"
        5 -> "Pokémon LeafGreen (#5)"
        else -> if (value == 0) "Unknown" else "Game #$value"
    }

internal fun gen3BallName(value: Int): String = when (value) {
        1 -> "Master Ball (#1)"
        2 -> "Ultra Ball (#2)"
        3 -> "Great Ball (#3)"
        4 -> "Poké Ball (#4)"
        5 -> "Safari Ball (#5)"
        6 -> "Net Ball (#6)"
        7 -> "Dive Ball (#7)"
        8 -> "Nest Ball (#8)"
        9 -> "Repeat Ball (#9)"
        10 -> "Timer Ball (#10)"
        11 -> "Luxury Ball (#11)"
        12 -> "Premier Ball (#12)"
        else -> if (value == 0) "Unknown" else "Ball #$value"
    }

internal fun gen5BallName(value: Int): String = when (value) {
        1 -> "Master Ball (#1)"
        2 -> "Ultra Ball (#2)"
        3 -> "Great Ball (#3)"
        4 -> "Poké Ball (#4)"
        5 -> "Safari Ball (#5)"
        6 -> "Net Ball (#6)"
        7 -> "Dive Ball (#7)"
        8 -> "Nest Ball (#8)"
        9 -> "Repeat Ball (#9)"
        10 -> "Timer Ball (#10)"
        11 -> "Luxury Ball (#11)"
        12 -> "Premier Ball (#12)"
        13 -> "Dusk Ball (#13)"
        14 -> "Heal Ball (#14)"
        15 -> "Quick Ball (#15)"
        16 -> "Cherish Ball (#16)"
        17 -> "Fast Ball (#17)"
        18 -> "Level Ball (#18)"
        19 -> "Lure Ball (#19)"
        20 -> "Heavy Ball (#20)"
        21 -> "Love Ball (#21)"
        22 -> "Friend Ball (#22)"
        23 -> "Moon Ball (#23)"
        24 -> "Sport Ball (#24)"
        25 -> "Dream Ball (#25)"
        else -> if (value == 0) "Unknown" else "Ball #$value"
    }

internal fun pokemonLanguageName(value: Int): String = when (value) {
        1 -> "Japanese"
        2 -> "English"
        3 -> "French"
        4 -> "Italian"
        5 -> "German"
        7 -> "Spanish"
        8 -> "Korean"
        9 -> "Chinese (Simplified)"
        10 -> "Chinese (Traditional)"
        else -> "Unknown ($value)"
    }

internal fun gen2GenderRatioLabel(code:String):String=when(code){"GENDER_F0"->"Male only";"GENDER_F100"->"Female only";"GENDER_F12_5"->"12.5% female / 87.5% male";"GENDER_F25"->"25% female / 75% male";"GENDER_F50"->"50% female / 50% male";"GENDER_F75"->"75% female / 25% male";"GENDER_UNKNOWN"->"Genderless";else->"Unknown"}

internal fun gen2EggGroupLabel(code:String):String=when(code){"EGG_MONSTER"->"Monster";"EGG_WATER_1"->"Water 1";"EGG_BUG"->"Bug";"EGG_FLYING"->"Flying";"EGG_GROUND"->"Ground (Field)";"EGG_FAIRY"->"Fairy";"EGG_PLANT"->"Plant (Grass)";"EGG_HUMANSHAPE"->"Humanshape (Human-Like)";"EGG_WATER_3"->"Water 3";"EGG_MINERAL"->"Mineral";"EGG_INDETERMINATE"->"Indeterminate (Amorphous)";"EGG_WATER_2"->"Water 2";"EGG_DITTO"->"Ditto";"EGG_DRAGON"->"Dragon";"EGG_NONE"->"No Eggs Discovered";else->"Unknown"}

internal fun gen2StatRelationLabel(relation:Int):String=when{relation<0->"Attack lower than Defense";relation>0->"Attack higher than Defense";else->"Attack equal to Defense"}

internal fun gen1ToGen7PkMismatch(
    a: MainActivity.PokemonEntry,
    b: MainActivity.PokemonEntry
): String? = when {
    !a.checksumValid || !b.checksumValid -> "PK7 checksum"
    a.species != b.species -> "species"
    a.nickname != b.nickname -> "nickname"
    a.isNicknamed != b.isNicknamed -> "nickname flag"
    a.level != b.level -> "level"
    a.heldItem != b.heldItem -> "held item"
    a.tid != b.tid -> "Trainer ID"
    a.sid != b.sid -> "Secret ID"
    a.experience != b.experience -> "experience"
    a.ability != b.ability -> "ability"
    a.abilityNumber != b.abilityNumber -> "ability slot"
    a.pid != b.pid -> "PID"
    a.nature != b.nature -> "nature"
    a.gender != b.gender -> "gender"
    a.form != b.form -> "form"
    !a.evs.contentEquals(b.evs) -> "EVs"
    !a.moves.contentEquals(b.moves) -> "moves"
    !a.movePP.contentEquals(b.movePP) -> "move PP"
    !a.ivs.contentEquals(b.ivs) -> "IVs"
    a.isEgg != b.isEgg -> "Egg flag"
    a.otName != b.otName -> "Original Trainer name"
    a.friendship != b.friendship -> "friendship"
    a.currentHandler != b.currentHandler -> "current handler"
    a.pokerusDays != b.pokerusDays || a.pokerusStrain != b.pokerusStrain -> "Pokérus"
    a.shiny != b.shiny -> "shiny state"
    a.language != b.language -> "language"
    a.markingValue != b.markingValue -> "markings"
    a.fatefulEncounter != b.fatefulEncounter -> "fateful encounter flag"
    !a.relearnMoves.contentEquals(b.relearnMoves) -> "relearn moves"
    a.eggLocation != b.eggLocation -> "Egg location"
    a.metLocation != b.metLocation -> "met location"
    a.ball != b.ball -> "Poké Ball"
    a.metLevel != b.metLevel -> "met level"
    a.otGender != b.otGender -> "Original Trainer gender"
    a.originGame != b.originGame -> "origin game"
    a.country != b.country -> "country"
    a.region != b.region -> "region"
    a.consoleRegion != b.consoleRegion -> "console region"
    a.eggYear != b.eggYear || a.eggMonth != b.eggMonth || a.eggDay != b.eggDay -> "Egg date"
    a.metYear != b.metYear || a.metMonth != b.metMonth || a.metDay != b.metDay -> "met date"
    a.hyperTrainFlags != b.hyperTrainFlags -> "Hyper Training flags"
    else -> null
}

internal fun gen2ForwardPkMismatch(
    a: MainActivity.PokemonEntry,
    b: MainActivity.PokemonEntry
): String? = when {
    !a.checksumValid || !b.checksumValid -> "checksum"
    a.pid != b.pid -> "PID"
    a.species != b.species -> "species"
    a.nickname != b.nickname -> "nickname"
    a.isNicknamed != b.isNicknamed -> "nickname flag"
    a.level != b.level -> "level"
    a.heldItem != b.heldItem -> "held item"
    a.tid != b.tid -> "Trainer ID"
    a.sid != b.sid -> "Secret ID"
    a.experience != b.experience -> "experience"
    a.ability != b.ability -> "ability"
    a.abilityNumber != b.abilityNumber -> "ability slot"
    a.nature != b.nature -> "nature"
    a.gender != b.gender -> "gender"
    a.form != b.form -> "form"
    !a.evs.contentEquals(b.evs) -> "EVs"
    !a.moves.contentEquals(b.moves) -> "moves"
    !a.movePP.contentEquals(b.movePP) -> "move PP"
    !a.ivs.contentEquals(b.ivs) -> "IVs"
    a.isEgg != b.isEgg -> "Egg flag"
    a.otName != b.otName -> "Original Trainer name"
    a.friendship != b.friendship -> "friendship"
    a.currentHandler != b.currentHandler -> "current handler"
    a.pokerusDays != b.pokerusDays || a.pokerusStrain != b.pokerusStrain -> "Pokérus"
    a.shiny != b.shiny -> "shiny state"
    a.language != b.language -> "language"
    a.markingValue != b.markingValue -> "markings"
    a.fatefulEncounter != b.fatefulEncounter -> "fateful encounter flag"
    !a.relearnMoves.contentEquals(b.relearnMoves) -> "relearn moves"
    a.eggLocation != b.eggLocation -> "Egg location"
    a.metLocation != b.metLocation -> "met location"
    a.ball != b.ball -> "Poké Ball"
    a.metLevel != b.metLevel -> "met level"
    a.otGender != b.otGender -> "Original Trainer gender"
    a.originGame != b.originGame -> "origin game"
    a.country != b.country -> "country"
    a.region != b.region -> "region"
    a.consoleRegion != b.consoleRegion -> "console region"
    a.eggYear != b.eggYear || a.eggMonth != b.eggMonth || a.eggDay != b.eggDay -> "Egg date"
    a.metYear != b.metYear || a.metMonth != b.metMonth || a.metDay != b.metDay -> "met date"
    a.hyperTrainFlags != b.hyperTrainFlags -> "Hyper Training flags"
    else -> null
}

private val gen7MemePublicDer = byteArrayOf(
    0x30,0x7C,0x30,0x0D,0x06,0x09,0x2A,0x86.toByte(),0x48,0x86.toByte(),0xF7.toByte(),0x0D,0x01,0x01,0x01,0x05,
    0x00,0x03,0x6B,0x00,0x30,0x68,0x02,0x61,0x00,
    0xB6.toByte(),0x1E,0x19,0x20,0x91.toByte(),0xF9.toByte(),0x0A,0x8F.toByte(),0x76,0xA6.toByte(),0xEA.toByte(),0xAA.toByte(),0x9A.toByte(),0x3C,0xE5.toByte(),0x8C.toByte(),
    0x86.toByte(),0x3F,0x39,0xAE.toByte(),0x25,0x3F,0x03,0x78,0x16,0xF5.toByte(),0x97.toByte(),0x58,0x54,0xE0.toByte(),0x7A,0x9A.toByte(),
    0x45,0x66,0x01,0xE7.toByte(),0xC9.toByte(),0x4C,0x29,0x75,0x9F.toByte(),0xE1.toByte(),0x55,0xC0.toByte(),0x64,0xED.toByte(),0xDF.toByte(),0xA1.toByte(),
    0x11,0x44,0x3F,0x81.toByte(),0xEF.toByte(),0x1A,0x42,0x8C.toByte(),0xF6.toByte(),0xCD.toByte(),0x32,0xF9.toByte(),0xDA.toByte(),0xC9.toByte(),0xD4.toByte(),0x8E.toByte(),
    0x94.toByte(),0xCF.toByte(),0xB3.toByte(),0xF6.toByte(),0x90.toByte(),0x12,0x0E,0x8E.toByte(),0x6B,0x91.toByte(),0x11,0xAD.toByte(),0xDA.toByte(),0xF1.toByte(),0x1E,0x7C,
    0x96.toByte(),0x20,0x8C.toByte(),0x37,0xC0.toByte(),0x14,0x3F,0xF2.toByte(),0xBF.toByte(),0x3D,0x7E,0x83.toByte(),0x11,0x41,0xA9.toByte(),0x73,
    0x02,0x03,0x01,0x00,0x01
)

private val gen7MemeModulus = byteArrayOf(
    0xB6.toByte(),0x1E,0x19,0x20,0x91.toByte(),0xF9.toByte(),0x0A,0x8F.toByte(),0x76,0xA6.toByte(),0xEA.toByte(),0xAA.toByte(),0x9A.toByte(),0x3C,0xE5.toByte(),0x8C.toByte(),
    0x86.toByte(),0x3F,0x39,0xAE.toByte(),0x25,0x3F,0x03,0x78,0x16,0xF5.toByte(),0x97.toByte(),0x58,0x54,0xE0.toByte(),0x7A,0x9A.toByte(),
    0x45,0x66,0x01,0xE7.toByte(),0xC9.toByte(),0x4C,0x29,0x75,0x9F.toByte(),0xE1.toByte(),0x55,0xC0.toByte(),0x64,0xED.toByte(),0xDF.toByte(),0xA1.toByte(),
    0x11,0x44,0x3F,0x81.toByte(),0xEF.toByte(),0x1A,0x42,0x8C.toByte(),0xF6.toByte(),0xCD.toByte(),0x32,0xF9.toByte(),0xDA.toByte(),0xC9.toByte(),0xD4.toByte(),0x8E.toByte(),
    0x94.toByte(),0xCF.toByte(),0xB3.toByte(),0xF6.toByte(),0x90.toByte(),0x12,0x0E,0x8E.toByte(),0x6B,0x91.toByte(),0x11,0xAD.toByte(),0xDA.toByte(),0xF1.toByte(),0x1E,0x7C,
    0x96.toByte(),0x20,0x8C.toByte(),0x37,0xC0.toByte(),0x14,0x3F,0xF2.toByte(),0xBF.toByte(),0x3D,0x7E,0x83.toByte(),0x11,0x41,0xA9.toByte(),0x73
)

private val gen7MemePrivateExponent = byteArrayOf(
    0x77,0x54,0x55,0x66,0x8F.toByte(),0xFF.toByte(),0x3C,0xBA.toByte(),0x30,0x26,0xC2.toByte(),0xD0.toByte(),0xB2.toByte(),0x6B,0x80.toByte(),
    0x85.toByte(),0x89.toByte(),0x59,0x58,0x34,0x11,0x57,0xAE.toByte(),0xB0.toByte(),0x3B,0x6B,0x04,0x95.toByte(),0xEE.toByte(),0x57,0x80.toByte(),0x3E,
    0x21,0x86.toByte(),0xEB.toByte(),0x6C,0xB2.toByte(),0xEB.toByte(),0x62,0xA7.toByte(),0x1D,0xF1.toByte(),0x8A.toByte(),0x3C,0x9C.toByte(),0x65,0x79,0x07,0x76,
    0x70,0x96.toByte(),0x1B,0x3A,0x61,0x02,0xDA.toByte(),0xBE.toByte(),0x5A,0x19,0x4A,0xB5.toByte(),0x8C.toByte(),0x32,0x50,0xAE.toByte(),0xD5.toByte(),
    0x97.toByte(),0xFC.toByte(),0x78,0x97.toByte(),0x8A.toByte(),0x32,0x6D,0xB1.toByte(),0xD7.toByte(),0xB2.toByte(),0x8D.toByte(),0xCC.toByte(),0xCB.toByte(),0x2A,0x3E,0x01,0x4E,
    0xDB.toByte(),0xD3.toByte(),0x97.toByte(),0xAD.toByte(),0x33,0xB8.toByte(),0xF2.toByte(),0x8C.toByte(),0xD5.toByte(),0x25,0x05,0x42,0x51
)

private fun aesEcbEncryptBlock(block: ByteArray, key: ByteArray): ByteArray {
    val cipher = Cipher.getInstance("AES/ECB/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
    return cipher.doFinal(block)
}

private fun xor16(a: ByteArray, b: ByteArray): ByteArray =
    ByteArray(16) { i -> (a[i].toInt() xor b[i].toInt()).toByte() }

private fun memeAesEncrypt96(input: ByteArray, key: ByteArray): ByteArray {
    require(input.size == 0x60)
    val out = ByteArray(0x60)
    var chain = ByteArray(16)

    for (blockIndex in 0 until 6) {
        val off = blockIndex * 16
        val block = input.copyOfRange(off, off + 16)
        chain = aesEcbEncryptBlock(xor16(block, chain), key)
        System.arraycopy(chain, 0, out, off, 16)
    }

    val mixed = xor16(chain, out.copyOfRange(0, 16))
    val subkey = ByteArray(16)
    for (i in 0 until 16 step 2) {
        val b1 = mixed[i].toInt() and 0xFF
        val b2 = mixed[i + 1].toInt() and 0xFF
        subkey[i] = (((b1 shl 1) and 0xFF) or (b2 ushr 7)).toByte()
        var next = (b2 shl 1) and 0xFF
        if (i + 2 < 16) next = next or ((mixed[i + 2].toInt() and 0xFF) ushr 7)
        subkey[i + 1] = next.toByte()
    }
    if ((mixed[0].toInt() and 0x80) != 0)
        subkey[15] = (subkey[15].toInt() xor 0x87).toByte()

    chain = ByteArray(16)
    for (i in 0 until 6) {
        val off = (6 - i - 1) * 16
        val block = out.copyOfRange(off, off + 16)
        val x = xor16(block, subkey)
        val enc = aesEcbEncryptBlock(x, key)
        val finalBlock = xor16(enc, chain)
        System.arraycopy(finalBlock, 0, out, off, 16)
        chain = x
    }
    return out
}

private fun toFixedUnsigned(value: BigInteger, length: Int): ByteArray {
    val bytes = value.toByteArray()
    if (bytes.size == length) return bytes
    if (bytes.size == length + 1 && bytes[0].toInt() == 0)
        return bytes.copyOfRange(1, bytes.size)
    if (bytes.size > length)
        return bytes.copyOfRange(bytes.size - length, bytes.size)
    val out = ByteArray(length)
    System.arraycopy(bytes, 0, out, length - bytes.size, bytes.size)
    return out
}

private fun memeRsaPrivate96(input: ByteArray): ByteArray {
    require(input.size == 0x60)
    val n = BigInteger(1, gen7MemeModulus)
    val d = BigInteger(1, gen7MemePrivateExponent)
    return toFixedUnsigned(BigInteger(1, input).modPow(d, n), 0x60)
}

internal fun signGen7SaveInPlace(data: ByteArray, sizeSm: Int, sizeUsum: Int) {
    require(data.size == sizeSm || data.size == sizeUsum) {
        "Not a supported Gen 7 save."
    }

    val checksumTableOffset = data.size - 0x200
    val checksumSignedLength = if (data.size == sizeUsum) 0x150 else 0x140
    val signatureOffset = if (data.size == sizeUsum) 0x6C100 else 0x6BB00
    require(signatureOffset + 0x80 <= data.size)

    java.util.Arrays.fill(data, signatureOffset, signatureOffset + 0x80, 0.toByte())

    val sha256 = MessageDigest.getInstance("SHA-256")
    sha256.update(data, checksumTableOffset, checksumSignedLength)
    val checksumDigest = sha256.digest()
    System.arraycopy(checksumDigest, 0, data, signatureOffset, 0x20)

    val sigBlock = data.copyOfRange(signatureOffset, signatureOffset + 0x80)
    val sha1 = MessageDigest.getInstance("SHA-1")
    sha1.update(sigBlock, 0, 0x78)
    val integrity = sha1.digest()
    System.arraycopy(integrity, 0, sigBlock, 0x78, 8)

    val keySha1 = MessageDigest.getInstance("SHA-1")
    keySha1.update(gen7MemePublicDer)
    keySha1.update(sigBlock, 0, 0x20)
    val aesKey = keySha1.digest().copyOfRange(0, 16)

    val encrypted = memeAesEncrypt96(sigBlock.copyOfRange(0x20, 0x80), aesKey)
    encrypted[0] = (encrypted[0].toInt() and 0x7F).toByte()
    val rsa = memeRsaPrivate96(encrypted)
    System.arraycopy(rsa, 0, sigBlock, 0x20, 0x60)

    System.arraycopy(sigBlock, 0, data, signatureOffset, 0x80)
}


internal val GEN2_MAIL_ITEM_IDS=setOf(0x9e,0xb5,0xb6,0xb7,0xb8,0xb9,0xba,0xbb,0xbc,0xbd)

internal val GEN2_NO_EGGS_SPECIES=setOf(30,31,144,145,146,150,151,172,173,174,175,201,236,238,239,240,243,244,245,249,250,251)
internal val GEN2_GENDERLESS_SPECIES=setOf(81,82,100,101,120,121,132,137,144,145,146,150,151,201,233,243,244,245,249,250,251)
internal val GEN2_MALE_ONLY_SPECIES=setOf(32,33,34,106,107,128,236,237)
internal val GEN2_FEMALE_ONLY_SPECIES=setOf(29,30,31,113,115,124,238,241,242)

internal val GEN2_GENDER_F12_5_SPECIES=setOf(1,2,3,4,5,6,7,8,9,133,134,135,136,138,139,140,141,142,143,152,153,154,155,156,157,158,159,160,175,176,196,197)
internal val GEN2_GENDER_F25_SPECIES=setOf(58,59,63,64,65,66,67,68,125,126,239,240)
internal val GEN2_GENDER_F50_SPECIES=setOf(10,11,12,13,14,15,16,17,18,19,20,21,22,23,24,25,26,27,28,41,42,43,44,45,46,47,48,49,50,51,52,53,54,55,56,57,60,61,62,69,70,71,72,73,74,75,76,77,78,79,80,83,84,85,86,87,88,89,90,91,92,93,94,95,96,97,98,99,102,103,104,105,108,109,110,111,112,114,116,117,118,119,122,123,127,129,130,131,147,148,149,161,162,163,164,165,166,167,168,169,170,171,172,177,178,179,180,181,182,183,184,185,186,187,188,189,190,191,192,193,194,195,198,199,200,202,203,204,205,206,207,208,211,212,213,214,215,216,217,218,219,220,221,223,224,225,226,227,228,229,230,231,232,234,235,246,247,248)
internal val GEN2_GENDER_F75_SPECIES=setOf(35,36,37,38,39,40,173,174,209,210,222)


    private val GEN2_EGG_GROUP_MONSTER=1
private val GEN2_EGG_GROUP_WATER_1=2
private val GEN2_EGG_GROUP_BUG=3
private val GEN2_EGG_GROUP_FLYING=4
private val GEN2_EGG_GROUP_GROUND=5
private val GEN2_EGG_GROUP_FAIRY=6
private val GEN2_EGG_GROUP_PLANT=7
private val GEN2_EGG_GROUP_HUMANSHAPE=8
private val GEN2_EGG_GROUP_WATER_3=9
private val GEN2_EGG_GROUP_MINERAL=10
private val GEN2_EGG_GROUP_INDETERMINATE=11
private val GEN2_EGG_GROUP_WATER_2=12
private val GEN2_EGG_GROUP_DRAGON=13

internal val GEN2_CANONICAL_EGG_GROUPS=mapOf(
    1 to setOf(GEN2_EGG_GROUP_MONSTER,GEN2_EGG_GROUP_PLANT),
    2 to setOf(GEN2_EGG_GROUP_MONSTER,GEN2_EGG_GROUP_PLANT),
    3 to setOf(GEN2_EGG_GROUP_MONSTER,GEN2_EGG_GROUP_PLANT),
    4 to setOf(GEN2_EGG_GROUP_MONSTER,GEN2_EGG_GROUP_DRAGON),
    5 to setOf(GEN2_EGG_GROUP_MONSTER,GEN2_EGG_GROUP_DRAGON),
    6 to setOf(GEN2_EGG_GROUP_MONSTER,GEN2_EGG_GROUP_DRAGON),
    7 to setOf(GEN2_EGG_GROUP_MONSTER,GEN2_EGG_GROUP_WATER_1),
    8 to setOf(GEN2_EGG_GROUP_MONSTER,GEN2_EGG_GROUP_WATER_1),
    9 to setOf(GEN2_EGG_GROUP_MONSTER,GEN2_EGG_GROUP_WATER_1),
    10 to setOf(GEN2_EGG_GROUP_BUG),
    11 to setOf(GEN2_EGG_GROUP_BUG),
    12 to setOf(GEN2_EGG_GROUP_BUG),
    13 to setOf(GEN2_EGG_GROUP_BUG),
    14 to setOf(GEN2_EGG_GROUP_BUG),
    15 to setOf(GEN2_EGG_GROUP_BUG),
    16 to setOf(GEN2_EGG_GROUP_FLYING),
    17 to setOf(GEN2_EGG_GROUP_FLYING),
    18 to setOf(GEN2_EGG_GROUP_FLYING),
    19 to setOf(GEN2_EGG_GROUP_GROUND),
    20 to setOf(GEN2_EGG_GROUP_GROUND),
    21 to setOf(GEN2_EGG_GROUP_FLYING),
    22 to setOf(GEN2_EGG_GROUP_FLYING),
    23 to setOf(GEN2_EGG_GROUP_GROUND,GEN2_EGG_GROUP_DRAGON),
    24 to setOf(GEN2_EGG_GROUP_GROUND,GEN2_EGG_GROUP_DRAGON),
    25 to setOf(GEN2_EGG_GROUP_GROUND,GEN2_EGG_GROUP_FAIRY),
    26 to setOf(GEN2_EGG_GROUP_GROUND,GEN2_EGG_GROUP_FAIRY),
    27 to setOf(GEN2_EGG_GROUP_GROUND),
    28 to setOf(GEN2_EGG_GROUP_GROUND),
    29 to setOf(GEN2_EGG_GROUP_MONSTER,GEN2_EGG_GROUP_GROUND),
    32 to setOf(GEN2_EGG_GROUP_MONSTER,GEN2_EGG_GROUP_GROUND),
    33 to setOf(GEN2_EGG_GROUP_MONSTER,GEN2_EGG_GROUP_GROUND),
    34 to setOf(GEN2_EGG_GROUP_MONSTER,GEN2_EGG_GROUP_GROUND),
    35 to setOf(GEN2_EGG_GROUP_FAIRY),
    36 to setOf(GEN2_EGG_GROUP_FAIRY),
    37 to setOf(GEN2_EGG_GROUP_GROUND),
    38 to setOf(GEN2_EGG_GROUP_GROUND),
    39 to setOf(GEN2_EGG_GROUP_FAIRY),
    40 to setOf(GEN2_EGG_GROUP_FAIRY),
    41 to setOf(GEN2_EGG_GROUP_FLYING),
    42 to setOf(GEN2_EGG_GROUP_FLYING),
    43 to setOf(GEN2_EGG_GROUP_PLANT),
    44 to setOf(GEN2_EGG_GROUP_PLANT),
    45 to setOf(GEN2_EGG_GROUP_PLANT),
    46 to setOf(GEN2_EGG_GROUP_BUG,GEN2_EGG_GROUP_PLANT),
    47 to setOf(GEN2_EGG_GROUP_BUG,GEN2_EGG_GROUP_PLANT),
    48 to setOf(GEN2_EGG_GROUP_BUG),
    49 to setOf(GEN2_EGG_GROUP_BUG),
    50 to setOf(GEN2_EGG_GROUP_GROUND),
    51 to setOf(GEN2_EGG_GROUP_GROUND),
    52 to setOf(GEN2_EGG_GROUP_GROUND),
    53 to setOf(GEN2_EGG_GROUP_GROUND),
    54 to setOf(GEN2_EGG_GROUP_WATER_1,GEN2_EGG_GROUP_GROUND),
    55 to setOf(GEN2_EGG_GROUP_WATER_1,GEN2_EGG_GROUP_GROUND),
    56 to setOf(GEN2_EGG_GROUP_GROUND),
    57 to setOf(GEN2_EGG_GROUP_GROUND),
    58 to setOf(GEN2_EGG_GROUP_GROUND),
    59 to setOf(GEN2_EGG_GROUP_GROUND),
    60 to setOf(GEN2_EGG_GROUP_WATER_1),
    61 to setOf(GEN2_EGG_GROUP_WATER_1),
    62 to setOf(GEN2_EGG_GROUP_WATER_1),
    63 to setOf(GEN2_EGG_GROUP_HUMANSHAPE),
    64 to setOf(GEN2_EGG_GROUP_HUMANSHAPE),
    65 to setOf(GEN2_EGG_GROUP_HUMANSHAPE),
    66 to setOf(GEN2_EGG_GROUP_HUMANSHAPE),
    67 to setOf(GEN2_EGG_GROUP_HUMANSHAPE),
    68 to setOf(GEN2_EGG_GROUP_HUMANSHAPE),
    69 to setOf(GEN2_EGG_GROUP_PLANT),
    70 to setOf(GEN2_EGG_GROUP_PLANT),
    71 to setOf(GEN2_EGG_GROUP_PLANT),
    72 to setOf(GEN2_EGG_GROUP_WATER_3),
    73 to setOf(GEN2_EGG_GROUP_WATER_3),
    74 to setOf(GEN2_EGG_GROUP_MINERAL),
    75 to setOf(GEN2_EGG_GROUP_MINERAL),
    76 to setOf(GEN2_EGG_GROUP_MINERAL),
    77 to setOf(GEN2_EGG_GROUP_GROUND),
    78 to setOf(GEN2_EGG_GROUP_GROUND),
    79 to setOf(GEN2_EGG_GROUP_MONSTER,GEN2_EGG_GROUP_WATER_1),
    80 to setOf(GEN2_EGG_GROUP_MONSTER,GEN2_EGG_GROUP_WATER_1),
    81 to setOf(GEN2_EGG_GROUP_MINERAL),
    82 to setOf(GEN2_EGG_GROUP_MINERAL),
    83 to setOf(GEN2_EGG_GROUP_FLYING,GEN2_EGG_GROUP_GROUND),
    84 to setOf(GEN2_EGG_GROUP_FLYING),
    85 to setOf(GEN2_EGG_GROUP_FLYING),
    86 to setOf(GEN2_EGG_GROUP_WATER_1,GEN2_EGG_GROUP_GROUND),
    87 to setOf(GEN2_EGG_GROUP_WATER_1,GEN2_EGG_GROUP_GROUND),
    88 to setOf(GEN2_EGG_GROUP_INDETERMINATE),
    89 to setOf(GEN2_EGG_GROUP_INDETERMINATE),
    90 to setOf(GEN2_EGG_GROUP_WATER_3),
    91 to setOf(GEN2_EGG_GROUP_WATER_3),
    92 to setOf(GEN2_EGG_GROUP_INDETERMINATE),
    93 to setOf(GEN2_EGG_GROUP_INDETERMINATE),
    94 to setOf(GEN2_EGG_GROUP_INDETERMINATE),
    95 to setOf(GEN2_EGG_GROUP_MINERAL),
    96 to setOf(GEN2_EGG_GROUP_HUMANSHAPE),
    97 to setOf(GEN2_EGG_GROUP_HUMANSHAPE),
    98 to setOf(GEN2_EGG_GROUP_WATER_3),
    99 to setOf(GEN2_EGG_GROUP_WATER_3),
    100 to setOf(GEN2_EGG_GROUP_MINERAL),
    101 to setOf(GEN2_EGG_GROUP_MINERAL),
    102 to setOf(GEN2_EGG_GROUP_PLANT),
    103 to setOf(GEN2_EGG_GROUP_PLANT),
    104 to setOf(GEN2_EGG_GROUP_MONSTER),
    105 to setOf(GEN2_EGG_GROUP_MONSTER),
    106 to setOf(GEN2_EGG_GROUP_HUMANSHAPE),
    107 to setOf(GEN2_EGG_GROUP_HUMANSHAPE),
    108 to setOf(GEN2_EGG_GROUP_MONSTER),
    109 to setOf(GEN2_EGG_GROUP_INDETERMINATE),
    110 to setOf(GEN2_EGG_GROUP_INDETERMINATE),
    111 to setOf(GEN2_EGG_GROUP_MONSTER,GEN2_EGG_GROUP_GROUND),
    112 to setOf(GEN2_EGG_GROUP_MONSTER,GEN2_EGG_GROUP_GROUND),
    113 to setOf(GEN2_EGG_GROUP_FAIRY),
    114 to setOf(GEN2_EGG_GROUP_PLANT),
    115 to setOf(GEN2_EGG_GROUP_MONSTER),
    116 to setOf(GEN2_EGG_GROUP_WATER_1,GEN2_EGG_GROUP_DRAGON),
    117 to setOf(GEN2_EGG_GROUP_WATER_1,GEN2_EGG_GROUP_DRAGON),
    118 to setOf(GEN2_EGG_GROUP_WATER_2),
    119 to setOf(GEN2_EGG_GROUP_WATER_2),
    120 to setOf(GEN2_EGG_GROUP_WATER_3),
    121 to setOf(GEN2_EGG_GROUP_WATER_3),
    122 to setOf(GEN2_EGG_GROUP_HUMANSHAPE),
    123 to setOf(GEN2_EGG_GROUP_BUG),
    124 to setOf(GEN2_EGG_GROUP_HUMANSHAPE),
    125 to setOf(GEN2_EGG_GROUP_HUMANSHAPE),
    126 to setOf(GEN2_EGG_GROUP_HUMANSHAPE),
    127 to setOf(GEN2_EGG_GROUP_BUG),
    128 to setOf(GEN2_EGG_GROUP_GROUND),
    129 to setOf(GEN2_EGG_GROUP_WATER_2,GEN2_EGG_GROUP_DRAGON),
    130 to setOf(GEN2_EGG_GROUP_WATER_2,GEN2_EGG_GROUP_DRAGON),
    131 to setOf(GEN2_EGG_GROUP_MONSTER,GEN2_EGG_GROUP_WATER_1),
    133 to setOf(GEN2_EGG_GROUP_GROUND),
    134 to setOf(GEN2_EGG_GROUP_GROUND),
    135 to setOf(GEN2_EGG_GROUP_GROUND),
    136 to setOf(GEN2_EGG_GROUP_GROUND),
    137 to setOf(GEN2_EGG_GROUP_MINERAL),
    138 to setOf(GEN2_EGG_GROUP_WATER_1,GEN2_EGG_GROUP_WATER_3),
    139 to setOf(GEN2_EGG_GROUP_WATER_1,GEN2_EGG_GROUP_WATER_3),
    140 to setOf(GEN2_EGG_GROUP_WATER_1,GEN2_EGG_GROUP_WATER_3),
    141 to setOf(GEN2_EGG_GROUP_WATER_1,GEN2_EGG_GROUP_WATER_3),
    142 to setOf(GEN2_EGG_GROUP_FLYING),
    143 to setOf(GEN2_EGG_GROUP_MONSTER),
    147 to setOf(GEN2_EGG_GROUP_WATER_1,GEN2_EGG_GROUP_DRAGON),
    148 to setOf(GEN2_EGG_GROUP_WATER_1,GEN2_EGG_GROUP_DRAGON),
    149 to setOf(GEN2_EGG_GROUP_WATER_1,GEN2_EGG_GROUP_DRAGON),
    152 to setOf(GEN2_EGG_GROUP_MONSTER,GEN2_EGG_GROUP_PLANT),
    153 to setOf(GEN2_EGG_GROUP_MONSTER,GEN2_EGG_GROUP_PLANT),
    154 to setOf(GEN2_EGG_GROUP_MONSTER,GEN2_EGG_GROUP_PLANT),
    155 to setOf(GEN2_EGG_GROUP_GROUND),
    156 to setOf(GEN2_EGG_GROUP_GROUND),
    157 to setOf(GEN2_EGG_GROUP_GROUND),
    158 to setOf(GEN2_EGG_GROUP_MONSTER,GEN2_EGG_GROUP_WATER_1),
    159 to setOf(GEN2_EGG_GROUP_MONSTER,GEN2_EGG_GROUP_WATER_1),
    160 to setOf(GEN2_EGG_GROUP_MONSTER,GEN2_EGG_GROUP_WATER_1),
    161 to setOf(GEN2_EGG_GROUP_GROUND),
    162 to setOf(GEN2_EGG_GROUP_GROUND),
    163 to setOf(GEN2_EGG_GROUP_FLYING),
    164 to setOf(GEN2_EGG_GROUP_FLYING),
    165 to setOf(GEN2_EGG_GROUP_BUG),
    166 to setOf(GEN2_EGG_GROUP_BUG),
    167 to setOf(GEN2_EGG_GROUP_BUG),
    168 to setOf(GEN2_EGG_GROUP_BUG),
    169 to setOf(GEN2_EGG_GROUP_FLYING),
    170 to setOf(GEN2_EGG_GROUP_WATER_2),
    171 to setOf(GEN2_EGG_GROUP_WATER_2),
    176 to setOf(GEN2_EGG_GROUP_FLYING,GEN2_EGG_GROUP_FAIRY),
    177 to setOf(GEN2_EGG_GROUP_FLYING),
    178 to setOf(GEN2_EGG_GROUP_FLYING),
    179 to setOf(GEN2_EGG_GROUP_MONSTER,GEN2_EGG_GROUP_GROUND),
    180 to setOf(GEN2_EGG_GROUP_MONSTER,GEN2_EGG_GROUP_GROUND),
    181 to setOf(GEN2_EGG_GROUP_MONSTER,GEN2_EGG_GROUP_GROUND),
    182 to setOf(GEN2_EGG_GROUP_PLANT),
    183 to setOf(GEN2_EGG_GROUP_WATER_1,GEN2_EGG_GROUP_FAIRY),
    184 to setOf(GEN2_EGG_GROUP_WATER_1,GEN2_EGG_GROUP_FAIRY),
    185 to setOf(GEN2_EGG_GROUP_MINERAL),
    186 to setOf(GEN2_EGG_GROUP_WATER_1),
    187 to setOf(GEN2_EGG_GROUP_FAIRY,GEN2_EGG_GROUP_PLANT),
    188 to setOf(GEN2_EGG_GROUP_FAIRY,GEN2_EGG_GROUP_PLANT),
    189 to setOf(GEN2_EGG_GROUP_FAIRY,GEN2_EGG_GROUP_PLANT),
    190 to setOf(GEN2_EGG_GROUP_GROUND),
    191 to setOf(GEN2_EGG_GROUP_PLANT),
    192 to setOf(GEN2_EGG_GROUP_PLANT),
    193 to setOf(GEN2_EGG_GROUP_BUG),
    194 to setOf(GEN2_EGG_GROUP_WATER_1,GEN2_EGG_GROUP_GROUND),
    195 to setOf(GEN2_EGG_GROUP_WATER_1,GEN2_EGG_GROUP_GROUND),
    196 to setOf(GEN2_EGG_GROUP_GROUND),
    197 to setOf(GEN2_EGG_GROUP_GROUND),
    198 to setOf(GEN2_EGG_GROUP_FLYING),
    199 to setOf(GEN2_EGG_GROUP_MONSTER,GEN2_EGG_GROUP_WATER_1),
    200 to setOf(GEN2_EGG_GROUP_INDETERMINATE),
    202 to setOf(GEN2_EGG_GROUP_INDETERMINATE),
    203 to setOf(GEN2_EGG_GROUP_GROUND),
    204 to setOf(GEN2_EGG_GROUP_BUG),
    205 to setOf(GEN2_EGG_GROUP_BUG),
    206 to setOf(GEN2_EGG_GROUP_GROUND),
    207 to setOf(GEN2_EGG_GROUP_BUG),
    208 to setOf(GEN2_EGG_GROUP_MINERAL),
    209 to setOf(GEN2_EGG_GROUP_GROUND,GEN2_EGG_GROUP_FAIRY),
    210 to setOf(GEN2_EGG_GROUP_GROUND,GEN2_EGG_GROUP_FAIRY),
    211 to setOf(GEN2_EGG_GROUP_WATER_2),
    212 to setOf(GEN2_EGG_GROUP_BUG),
    213 to setOf(GEN2_EGG_GROUP_BUG),
    214 to setOf(GEN2_EGG_GROUP_BUG),
    215 to setOf(GEN2_EGG_GROUP_GROUND),
    216 to setOf(GEN2_EGG_GROUP_GROUND),
    217 to setOf(GEN2_EGG_GROUP_GROUND),
    218 to setOf(GEN2_EGG_GROUP_INDETERMINATE),
    219 to setOf(GEN2_EGG_GROUP_INDETERMINATE),
    220 to setOf(GEN2_EGG_GROUP_GROUND),
    221 to setOf(GEN2_EGG_GROUP_GROUND),
    222 to setOf(GEN2_EGG_GROUP_WATER_1,GEN2_EGG_GROUP_WATER_3),
    223 to setOf(GEN2_EGG_GROUP_WATER_1,GEN2_EGG_GROUP_WATER_2),
    224 to setOf(GEN2_EGG_GROUP_WATER_1,GEN2_EGG_GROUP_WATER_2),
    225 to setOf(GEN2_EGG_GROUP_WATER_1,GEN2_EGG_GROUP_GROUND),
    226 to setOf(GEN2_EGG_GROUP_WATER_1),
    227 to setOf(GEN2_EGG_GROUP_FLYING),
    228 to setOf(GEN2_EGG_GROUP_GROUND),
    229 to setOf(GEN2_EGG_GROUP_GROUND),
    230 to setOf(GEN2_EGG_GROUP_WATER_1,GEN2_EGG_GROUP_DRAGON),
    231 to setOf(GEN2_EGG_GROUP_GROUND),
    232 to setOf(GEN2_EGG_GROUP_GROUND),
    233 to setOf(GEN2_EGG_GROUP_MINERAL),
    234 to setOf(GEN2_EGG_GROUP_GROUND),
    235 to setOf(GEN2_EGG_GROUP_GROUND),
    237 to setOf(GEN2_EGG_GROUP_HUMANSHAPE),
    241 to setOf(GEN2_EGG_GROUP_GROUND),
    242 to setOf(GEN2_EGG_GROUP_FAIRY),
    246 to setOf(GEN2_EGG_GROUP_MONSTER),
    247 to setOf(GEN2_EGG_GROUP_MONSTER),
    248 to setOf(GEN2_EGG_GROUP_MONSTER),
)


internal data class Gen3BankBatchItem(
    val bankFile: File,
    val bankBytes: ByteArray,
    val pokemon: MainActivity.PokemonEntry
)

internal data class Gen3BankPartyFailure(
    val title: String,
    val message: String
)

internal fun gen3BankPartyCompletionMessage(copyOnly: Boolean, count: Int): String =
    if(copyOnly) "Copied $count Pokémon to Party; Bank originals unchanged"
    else "Withdrew $count Pokémon to Party and verified"

internal fun finishGen3BankPartySuccess(
    copyOnly: Boolean,
    count: Int,
    recoverySet: ExactBankRecoverySet
): String {
    val message=gen3BankPartyCompletionMessage(copyOnly,count)
    if(recoverySet.cleanupExact()) return message
    val retained=recoverySet.retainedNames()
    return message +
        ". One or more temporary exact Bank recovery snapshots changed or could not be removed safely, so they were retained for review." +
        (if(retained.isNotEmpty()) " Retained snapshots: $retained" else "")
}

internal fun restoreExactGen3BankPartyRecords(
    selected: List<Gen3BankBatchItem>,
    removed: List<Gen3BankBatchItem>
): Boolean {
    val selectedIdentities=selected.map { item ->
        runCatching {
            require(item.bankFile.absoluteFile==item.bankFile.canonicalFile)
            item.bankFile.canonicalPath
        }.getOrNull()
    }
    val removedIdentities=removed.map { item ->
        runCatching {
            require(item.bankFile.absoluteFile==item.bankFile.canonicalFile)
            item.bankFile.canonicalPath
        }.getOrNull()
    }
    if(selectedIdentities.any { it==null }||removedIdentities.any { it==null })return false
    if(selectedIdentities.filterNotNull().distinct().size!=selected.size||
        removedIdentities.filterNotNull().distinct().size!=removed.size)return false
    val selectedByIdentity=selected.indices.associateBy { selectedIdentities[it]!! }
    val removedBound=removed.indices.map { index ->
        val selectedIndex=selectedByIdentity[removedIdentities[index]!!]
        selectedIndex!=null&&removed[index].bankBytes.contentEquals(selected[selectedIndex].bankBytes)
    }.all { it }
    if(!removedBound)return false
    removed.forEach { item ->
        runCatching {
            if(!item.bankFile.exists()) {
                require(item.bankFile.createNewFile())
                val writeFailure=runCatching { item.bankFile.writeBytes(item.bankBytes) }.exceptionOrNull()
                val exact=runCatching {
                    item.bankFile.isFile&&item.bankFile.readBytes().contentEquals(item.bankBytes)
                }.getOrDefault(false)
                if(!exact&&writeFailure!=null) {
                    val partial=runCatching {
                        if(item.bankFile.isFile)item.bankFile.readBytes() else null
                    }.getOrNull()
                    if(partial!=null&&partial.size<item.bankBytes.size&&
                        item.bankBytes.copyOf(partial.size).contentEquals(partial)) {
                        runCatching {
                            require(item.bankFile.absoluteFile==item.bankFile.canonicalFile)
                            require(item.bankFile.delete()&&!item.bankFile.exists())
                        }
                    }
                }
            }
        }
    }
    val restored=selected.map { item ->
        runCatching {
            item.bankFile.isFile && item.bankFile.readBytes().contentEquals(item.bankBytes)
        }.getOrDefault(false)
    }
    return restored.all { it }
}

internal fun finishGen3BankPartyFailure(
    copyOnly: Boolean,
    errorMessage: String?,
    bankRestored: Boolean,
    saveRestored: Boolean,
    backup: File?,
    recoverySet: ExactBankRecoverySet
): Gen3BankPartyFailure {
    val recoveryClean = if(bankRestored && saveRestored) {
        recoverySet.cleanupExact()
    } else {
        false
    }
    val retained = recoverySet.retainedNames()
    val recovery = when {
        bankRestored && saveRestored && recoveryClean ->
            "The original save and Bank records were preserved or restored."
        bankRestored && saveRestored ->
            "The original save and Bank records were preserved or restored. One or more temporary exact Bank recovery snapshots changed or could not be removed safely and were retained for review."
        bankRestored ->
            "Bank entries were restored. Restore the retained save backup before editing again."
        saveRestored ->
            "The original save was restored. Bank recovery snapshots were retained; review Bank before editing."
        else ->
            "Automatic rollback was incomplete. The save backup and Bank recovery snapshots were retained."
    }
    return Gen3BankPartyFailure(
        if(copyOnly) "Gen 3 Bank-to-party copy failed"
        else "Gen 3 Bank-to-party withdrawal failed",
        (errorMessage ?: "Unknown error") + "\n\n" + recovery +
            (backup?.let { "\nRecovery backup: ${it.name}" } ?: "") +
            (if(retained.isNotEmpty()) "\nBank recovery snapshots: $retained" else "")
    )
}

internal data class PseSelectedBankBatchResult(
    val moved: Int=0,
    val failure: String?=null,
    val notice: String?=null
)

internal fun retainedBankBackupMatches(
    backup: File?,
    expected: ByteArray,
    kept: Boolean
): Boolean = backup?.let { file ->
    runCatching {
        file.absoluteFile==file.canonicalFile &&
            file.isFile && kept && file.readBytes().contentEquals(expected)
    }.getOrDefault(false)
} ?: false

internal fun exactBankPathsAbsent(paths: List<File>): Boolean {
    val identities=paths.map { path ->
        runCatching {
            require(path.absoluteFile==path.canonicalFile)
            path.canonicalPath
        }.getOrNull()
    }
    if(identities.any { it==null }||identities.filterNotNull().distinct().size!=paths.size)return false
    val absent=paths.map { path ->
        runCatching {
            require(path.absoluteFile==path.canonicalFile)
            !path.exists()
        }.getOrDefault(false)
    }
    return absent.all { it }
}

internal fun requireGen3PartyBatchBackup(
    backup: File,
    expected: ByteArray,
    kept: Boolean,
    stage: Int
) {
    require(retainedBankBackupMatches(backup, expected, kept)) {
        when (stage) {
            0 -> "The retained Gen 3 party batch backup did not remain available."
            1 -> "The retained Gen 3 party batch backup changed before writing."
            else -> "The retained Gen 3 party batch backup changed after persistence."
        }
    }
}

internal fun gen3PartyBatchBackupStatus(verified: Boolean): String =
    if (verified) {
        " The exact Keep-pinned Gen 3 party batch backup was reopened and verified."
    } else {
        " The exact Keep-pinned Gen 3 party batch backup was not verified; keep any recovery file and Bank records for review."
    }

internal fun gen3PartyBatchRecoveryMessage(
    writeStarted: Boolean,
    bankClean: Boolean,
    restored: Boolean,
    toBank: Boolean,
    retainedBackup: Boolean
): String {
    val source = when {
        !writeStarted && bankClean -> "No save changes or new Bank entries were kept."
        !writeStarted -> "The save was not written, but some staged Bank files need manual review."
        restored && bankClean -> "The reviewed save was restored and verified; no new Bank entries were kept."
        restored -> "The reviewed save was restored, but some new Bank files could not be removed. Review PSE Bank before editing again."
        toBank -> "Source rollback could not be verified. Staged and finalized Bank files were retained for recovery. Restore the retained save backup and review PSE Bank before editing again."
        else -> "Automatic rollback could not be verified. Restore the retained recovery backup before editing again."
    }
    return source + gen3PartyBatchBackupStatus(retainedBackup)
}

internal fun restoreExactMissingGen3BankFile(
    file: File,
    expected: ByteArray
): Boolean = runCatching {
    require(file.absoluteFile==file.canonicalFile) {
        "The Gen 3 Bank recovery path is unresolved or noncanonical."
    }
    if (!file.exists()) {
        require(file.createNewFile()) {
            "A Gen 3 Bank recovery path could not be reserved."
        }
        val writeFailure=runCatching { file.writeBytes(expected) }.exceptionOrNull()
        val exact=runCatching {
            file.isFile&&file.readBytes().contentEquals(expected)
        }.getOrDefault(false)
        if(!exact&&writeFailure!=null) {
            val partial=runCatching { if(file.isFile)file.readBytes() else null }.getOrNull()
            if(partial!=null&&partial.size<expected.size&&expected.copyOf(partial.size).contentEquals(partial)) {
                runCatching {
                    require(file.absoluteFile==file.canonicalFile)
                    require(file.delete()&&!file.exists())
                }
            }
        }
    }
    file.isFile && file.readBytes().contentEquals(expected)
}.getOrDefault(false)

internal fun exactGen3BankRecoverySnapshots(
    files: List<File>,
    expected: List<ByteArray>
): Boolean {
    if (files.size != expected.size) return false
    val identities=files.map { file ->
        runCatching {
            require(file.absoluteFile==file.canonicalFile)
            file.canonicalPath
        }.getOrNull()
    }
    if(identities.any { it==null }||identities.filterNotNull().distinct().size!=files.size)return false
    val verified=files.indices.map { index ->
        runCatching {
            files[index].isFile &&
                files[index].readBytes().contentEquals(expected[index])
        }.getOrDefault(false)
    }
    return verified.all { it }
}

internal fun cleanupExactBankRecoverySnapshots(
    files: List<File>,
    expected: List<ByteArray>
): Boolean {
    if (files.size != expected.size) return false
    val identities=files.map { file ->
        runCatching {
            require(file.absoluteFile==file.canonicalFile)
            file.canonicalPath
        }.getOrNull()
    }
    if(identities.any { it==null }||identities.filterNotNull().distinct().size!=files.size)return false
    var clean=true
    files.indices.forEach { index ->
        val file=files[index]
        val bytes=expected[index]
        val removed=runCatching {
            if(file.exists()){
                require(file.isFile && file.readBytes().contentEquals(bytes)){
                    "A Bank recovery snapshot changed; it was retained for review."
                }
                require(file.delete()){
                    "An exact Bank recovery snapshot could not be removed."
                }
            }
            require(!file.exists()){
                "An exact Bank recovery snapshot still exists."
            }
        }.isSuccess
        if(!removed)clean=false
    }
    return clean
}

internal data class SelectedGen3BankWithdrawalCompletion(
    val message: String,
    val recoveryClean: Boolean
)

internal fun finishSelectedGen3BankWithdrawal(
    recoveryFiles: List<File>,
    expected: List<ByteArray>,
    moved: Int,
    targetBoxName: String
): SelectedGen3BankWithdrawalCompletion {
    val recoveryClean=cleanupExactBankRecoverySnapshots(recoveryFiles, expected)
    return SelectedGen3BankWithdrawalCompletion(
        "$moved Gen 3 Pokémon moved to $targetBoxName and verified" +
            if(recoveryClean) "" else
                "; a Bank recovery snapshot was retained for review",
        recoveryClean
    )
}

internal data class SelectedGen2BankWithdrawalCompletion(
    val message: String,
    val recoveryClean: Boolean
)

internal fun finishSelectedGen2BankWithdrawalCompletion(
    recoveryFiles: List<File>,
    expected: List<ByteArray>,
    moved: Int,
    targetBox: Int,
    copyOnly: Boolean = false
): SelectedGen2BankWithdrawalCompletion {
    val recoveryClean=cleanupExactBankRecoverySnapshots(recoveryFiles, expected)
    return SelectedGen2BankWithdrawalCompletion(
        "$moved Gen 2 Pokémon ${if(copyOnly) "copied" else "moved"} to Box $targetBox and verified" +
            if(recoveryClean) "" else
                "; a Bank recovery snapshot was retained for review",
        recoveryClean
    )
}

internal fun finishSelectedGen2BankWithdrawal(
    recoveryFiles: List<File>,
    expected: List<ByteArray>,
    moved: Int,
    targetBox: Int
): String = finishSelectedGen2BankWithdrawalCompletion(
    recoveryFiles, expected, moved, targetBox
).message

internal fun finishSelectedGen2BankWithdrawal(
    recoveryFiles: List<File>,
    expected: List<ByteArray>,
    moved: Int,
    targetBox: Int,
    destinationBound: Boolean,
    destination: File,
    expectedDestination: ByteArray,
    backup: File,
    expectedBackup: ByteArray,
    kept: Boolean,
    removed: List<Pair<File, ByteArray>>,
    copyOnly: Boolean = false
): String {
    val completion=finishSelectedGen2BankWithdrawalCompletion(
        recoveryFiles, expected, moved, targetBox, copyOnly
    )
    require(destinationBound &&
        destination.isFile && destination.readBytes().contentEquals(expectedDestination) &&
        retainedBankBackupMatches(backup, expectedBackup, kept) &&
        (copyOnly && removed.isEmpty() || !copyOnly && removed.size == moved && exactBankPathsAbsent(removed.map { it.first })) &&
        (!completion.recoveryClean || exactBankPathsAbsent(recoveryFiles))) {
        "The verified Gen 2 destination, Bank originals or retained destination backup changed during recovery cleanup."
    }
    return completion.message
}

internal class ExactBankRecoverySet(private val prefix:String="PSE_G3_BankPartyRecovery_") {
    private val entries=ArrayList<Pair<File,ByteArray>>()

    fun capture(bytes: ByteArray, directory: File) {
        require(directory.absoluteFile==directory.canonicalFile&&directory.isDirectory) {
            "The Bank recovery directory is unresolved, noncanonical or unavailable."
        }
        val file=File.createTempFile(prefix, ".tmp", directory)
        entries.add(file to bytes.copyOf())
        require(file.absoluteFile==file.canonicalFile&&file.parentFile==directory) {
            "A Bank recovery snapshot was not created at its canonical directory identity."
        }
        file.writeBytes(bytes)
        require(file.isFile && file.readBytes().contentEquals(bytes)) {
            "A Bank recovery snapshot did not verify."
        }
    }

    private fun hasUniqueCanonicalIdentities(): Boolean {
        val identities=entries.map { (file,_) ->
            runCatching {
                require(file.absoluteFile==file.canonicalFile)
                file.canonicalPath
            }.getOrNull()
        }
        return identities.none { it==null }&&
            identities.filterNotNull().distinct().size==entries.size
    }

    fun matches(): Boolean {
        if(!hasUniqueCanonicalIdentities())return false
        val exactMatches=entries.map { (file,bytes) ->
            runCatching {
                require(file.absoluteFile==file.canonicalFile)
                file.isFile && file.readBytes().contentEquals(bytes)
            }.getOrDefault(false)
        }
        return exactMatches.all { it }
    }

    fun cleanupExact(): Boolean {
        if(!hasUniqueCanonicalIdentities())return false
        var clean=true
        entries.forEach { (file,bytes) ->
            if(!file.exists()) return@forEach
            val exact=runCatching {
                require(file.absoluteFile==file.canonicalFile)
                file.isFile && file.readBytes().contentEquals(bytes)
            }.getOrDefault(false)
            if(!exact) {
                clean=false
            } else {
                val removed=runCatching {
                    file.delete() || !file.exists()
                }.getOrDefault(false)
                if(!removed || file.exists()) clean=false
            }
        }
        return clean
    }

    fun retainedNames(): String =
        entries.map { it.first }.filter { it.exists() }.joinToString(", ") { it.name }
}

internal fun createGen1ToGen3BatchRecovery(
    expected:List<ByteArray>,
    directory:File
):ExactBankRecoverySet {
    val recovery=ExactBankRecoverySet("PSE_G1ToG3_BatchRecovery_")
    expected.forEach{recovery.capture(it,directory)}
    require(recovery.matches()) { "The exact Gen 1 Bank recovery set did not verify." }
    return recovery
}

internal fun sameGen1ToGen3BatchPk3(
    a:MainActivity.PokemonEntry,
    b:MainActivity.PokemonEntry
):Boolean=
    a.checksumValid&&b.checksumValid&&a.pid==b.pid&&a.species==b.species&&
        a.tid==b.tid&&a.sid==b.sid&&a.nickname==b.nickname&&a.otName==b.otName&&
        a.experience==b.experience&&a.nature==b.nature&&a.shiny==b.shiny&&
        a.originGame==b.originGame&&a.ball==b.ball&&a.metLevel==b.metLevel&&
        a.language==b.language&&a.heldItem==b.heldItem&&a.friendship==b.friendship&&
        a.isEgg==b.isEgg&&a.moves.contentEquals(b.moves)&&
        a.movePP.contentEquals(b.movePP)&&a.evs.contentEquals(b.evs)&&
        a.ivs.contentEquals(b.ivs)

internal fun requireGen1ToGen3BatchRecoveryBoundary(
    destinationAndSourcesMatch:Boolean,
    backupMatches:Boolean,
    recovery:ExactBankRecoverySet,
    removed:List<Pair<File,ByteArray>>,
    expectedRemoved:Int,
    stage:Int
) {
    require(destinationAndSourcesMatch&&backupMatches&&recovery.matches()&&
        removed.size==expectedRemoved&&exactBankPathsAbsent(removed.map{it.first})) {
        when(stage) {
            0->"The destination, selected Bank records or retained recovery backup changed before writing."
            1->"The verified destination identity, retained backup, removed paths or Bank recovery set changed before cleanup."
            else->"The verified Gen 3 destination, retained backup, removed Bank batch or Bank recovery set changed after cleanup."
        }
    }
}

internal fun gen1ToGen3BatchDexesRegistered(
    data:ByteArray,
    dexes:List<Int>,
    map:IntArray?,
    game:String
):Boolean {
    if(map==null)return false
    val s0=map[0];val s1=map[1]
    if(s0<0||s1<0)return false
    val frlg=game.contains("FireRed")||game.contains("LeafGreen")
    val emerald=game.contains("Emerald")
    val seen2Rel=when{frlg->0x5F8;emerald->0x988;else->0x938}
    val seen3LargeRel=when{frlg->0x3A18;emerald->0x3B24;else->0x3A8C}
    val seen3SectionId=1+seen3LargeRel/3968
    val seen3Rel=seen3LargeRel%3968
    val sSeen3=map[seen3SectionId]
    if(sSeen3<0)return false
    return dexes.distinct().all{dex->
        val bit=dex-1;val mask=1 shl(bit and 7);val byte=bit/8
        intArrayOf(s0+0x28+byte,s0+0x5C+byte,s1+seen2Rel+byte,sSeen3+seen3Rel+byte)
            .all{it in data.indices&&(data[it].toInt() and mask)!=0}
    }
}

internal fun gen1ToGen3BatchRecoveryMessage(
    banksRestored:Boolean,
    saveRestored:Boolean
):String=when {
    banksRestored&&saveRestored->"The exact Gen 3 destination and every selected Gen 1 Bank record were restored or kept and verified."
    banksRestored->"Every selected Gen 1 Bank record was restored or kept, but destination recovery was not verified. Use the retained Gen 3 backup before editing again."
    saveRestored->"The exact Gen 3 destination was restored or kept, but one or more Gen 1 Bank records were not verified. Keep the remaining Bank records and recovery data for review."
    else->"Automatic recovery could not be fully verified. Stop editing and keep the retained backup and remaining files for review."
}

internal fun gen1ToGen3BatchRecoveryFailureNotice(recovery:ExactBankRecoverySet?):String {
    val names=recovery?.retainedNames().orEmpty()
    return if(names.isEmpty())"" else "\n\nBank recovery snapshots: "+names
}

internal fun finishGen1ToGen3BatchRecovery(recovery:ExactBankRecoverySet?):String=
    if(recovery==null||recovery.cleanupExact())"" else
        "; one or more exact Bank recoveries retained for review"

internal fun createGen1ToGen2BatchRecovery(
    expected:List<ByteArray>,
    directory:File
):ExactBankRecoverySet {
    val recovery=ExactBankRecoverySet("PSE_G1ToG2_BatchRecovery_")
    expected.forEach{recovery.capture(it,directory)}
    require(recovery.matches()) { "The exact Gen 1 Bank recovery set did not verify." }
    return recovery
}

internal fun requireGen1ToGen2BatchRecoveryBoundary(
    destinationMatches:Boolean,
    backupMatches:Boolean,
    recovery:ExactBankRecoverySet,
    removed:List<Pair<File,ByteArray>>,
    expectedRemoved:Int,
    stage:Int
) {
    require(destinationMatches&&backupMatches&&recovery.matches()&&
        removed.size==expectedRemoved&&exactBankPathsAbsent(removed.map{it.first})) {
        when(stage) {
            0->"The destination, selected Bank records or retained recovery backup changed before writing."
            1->"The verified destination identity, retained backup, removed paths or Bank recovery set changed before cleanup."
            else->"The verified Gen 2 destination, retained backup, removed Bank batch or Bank recovery set changed after cleanup."
        }
    }
}

internal fun gen1ToGen2BatchRecoveryMessage(
    banksRestored:Boolean,
    saveRestored:Boolean
):String=when {
    banksRestored&&saveRestored->"The exact Gen 2 destination and every selected Gen 1 Bank record were restored or kept and verified."
    banksRestored->"Every selected Gen 1 Bank record was restored or kept, but destination recovery was not verified. Use the retained Gen 2 backup before editing again."
    saveRestored->"The exact Gen 2 destination was restored or kept, but one or more Gen 1 Bank records were not verified. Keep the remaining Bank records and recovery data for review."
    else->"Automatic recovery could not be fully verified. Stop editing and keep the retained backup and remaining files for review."
}

internal fun gen1ToGen2BatchRecoveryFailureNotice(recovery:ExactBankRecoverySet?):String {
    val names=recovery?.retainedNames().orEmpty()
    return if(names.isEmpty())"" else "\n\nBank recovery snapshots: "+names
}

internal fun finishGen1ToGen2BatchRecovery(recovery:ExactBankRecoverySet?):String=
    if(recovery==null||recovery.cleanupExact())"" else
        "; one or more exact Bank recoveries retained for review"

internal data class Gen1ToGen2BatchDisclosure(
    val name:String,
    val dex:Int,
    val heldItem:Int,
    val moves:IntArray,
    val pp:IntArray,
    val ppUps:IntArray
)

internal fun gen1ToGen2BatchDisclosure(records:List<Gen1ToGen2BatchDisclosure>):String=buildString {
    append("Exact disclosed conversion effects for every selected record\n")
    records.forEachIndexed{index,record->
        append("\n${index+1}. ${record.name} → Gen 2 Pokédex #${record.dex}\n")
        append("• Gen 1 catch-rate byte ${record.heldItem} becomes Gen 2 held-item ID ${record.heldItem}.\n")
        for(slot in 0..3){
            val move=record.moves.getOrElse(slot){0};val pp=record.pp.getOrElse(slot){0};val ups=record.ppUps.getOrElse(slot){0}
            append(if(move==0)"• Move slot ${slot+1}: move #0 (empty) • PP $pp • PP Ups $ups\n" else "• Move slot ${slot+1}: move #$move • PP $pp • PP Ups $ups\n")
        }
    }
    append("\nNickname, OT, TID, level, EXP, Stat Exp and DVs are retained. Gen 2 friendship becomes 70; Pokérus and caught-data become 0 because Generation 1 stores none of those fields.\n")
    append("The original Gen 1 save remains unchanged. Exact Bank bytes remain until every reviewed native Gen 2 box record, Seen/Owned flag and primary checksum persists and reopens successfully. PSE retains destination and per-record Bank recovery snapshots and restores both sides independently on failure.\n\n")
    append("This is a PSE native-format conversion. It does not claim an official trade, verified Time Capsule history, encounter legality, legality certification or verified provenance. Choose one destination Box for the complete ordered batch, or Cancel to leave both sides unchanged.")
}

internal data class Gen1ToGen7BatchDisclosure(
    val name:String,
    val dex:Int,
    val sourceLevel:Int,
    val sourceExperience:Long,
    val sourceMoves:IntArray,
    val sourcePp:IntArray,
    val ppUps:IntArray,
    val sourceStatExp:IntArray,
    val catchRate:Int,
    val converted:MainActivity.PokemonEntry,
    val encryptionConstant:Long,
    val handler:String
)

internal fun gen1ToGen7BatchDisclosure(records:List<Gen1ToGen7BatchDisclosure>):String=buildString {
    append("Exact disclosed native PK7 conversion effects for every selected record\n")
    append("No in-memory move Legalise changes are applied in this batch. A record needing move changes is blocked and must use the cancellable individual Legalise review.\n")
    records.forEachIndexed{index,record->
        val q=record.converted
        append("\n${index+1}. ${record.name} → Gen 7 Pokédex #${record.dex}\n")
        for(slot in 0..3)append("• Move slot ${slot+1}: #${record.sourceMoves.getOrElse(slot){0}} • source PP ${record.sourcePp.getOrElse(slot){0}} → Gen 7 PP ${q.movePP.getOrElse(slot){0}} • PP Ups ${record.ppUps.getOrElse(slot){0}}\n")
        append("• Level ${record.sourceLevel}; EXP ${record.sourceExperience} → ${q.experience}; Stat Exp ${record.sourceStatExp.joinToString("/")} → EVs ${q.evs.joinToString("/")}; friendship → ${q.friendship}.\n")
        append("• Shiny ${q.shiny}; EC ${"%08X".format(record.encryptionConstant)}; PID ${"%08X".format(q.pid)}; SID 0; nature #${q.nature}; gender #${q.gender}; ability #${q.ability}, slot ${q.abilityNumber}.\n")
        append("• IVs ${q.ivs.joinToString("/")} with ${if(q.species==151)5 else 3} guaranteed flawless values; fateful encounter ${q.fatefulEncounter}.\n")
        append("• Current handler “${record.handler}”; language #${q.language}; held item 0; Ball #${q.ball}; met level ${q.metLevel}; met location #${q.metLocation}; origin #${q.originGame}; date ${q.metYear+2000}-${q.metMonth}-${q.metDay}.\n")
        append("• Gen 1 catch-rate byte ${record.catchRate}, source current PP, exact source version, egg/geographic/relearn/ribbon/marking/Pokérus/Hyper Training fields and data without native PK7 representation are reset, omitted or left empty. OT gender defaults to male because Gen 1 does not encode it.\n")
    }
    append("\nSpecies, nickname, original OT, TID, level, move IDs, PP Ups and shiny state are retained. The original Gen 1 save remains unchanged. Exact Bank bytes remain until every ordered native PK7 slot, Pokédex registration, Gen 7 checksum and destination reopen verifies. PSE retains destination and per-record Bank recovery snapshots and restores both sides independently on failure.\n\n")
    append("This is a PSE native-format conversion. It does not claim an official trade or migration, encounter legality, legality certification or verified provenance. Choose one destination Box for the complete ordered batch, or Cancel to leave both sides unchanged.")
}

internal data class Gen1ToGen3BatchDisclosure(
    val name:String,
    val dex:Int,
    val sourceLevel:Int,
    val sourceExperience:Long,
    val sourceMoves:IntArray,
    val sourcePp:IntArray,
    val ppUps:IntArray,
    val sourceStatExp:IntArray,
    val catchRate:Int,
    val converted:MainActivity.PokemonEntry
)

internal fun gen1ToGen3BatchDisclosure(records:List<Gen1ToGen3BatchDisclosure>):String=buildString {
    append("Exact disclosed native PK3 conversion effects for every selected record\n")
    append("No in-memory Legalise edits are applied in this batch. Every material native-format change is shown below.\n")
    records.forEachIndexed{index,record->
        val q=record.converted
        append("\n${index+1}. ${record.name} → Gen 3 Pokédex #${record.dex}\n")
        for(slot in 0..3)append("• Move slot ${slot+1}: #${record.sourceMoves.getOrElse(slot){0}} • PP ${record.sourcePp.getOrElse(slot){0}} • PP Ups ${record.ppUps.getOrElse(slot){0}}\n")
        append("• Level ${record.sourceLevel}; EXP ${record.sourceExperience}; shiny ${q.shiny}; PID ${"%08X".format(q.pid)} carries nature #${q.nature}; SID becomes 0.\n")
        append("• DVs become IVs ${q.ivs.joinToString("/")}; Special supplies both special IVs. Stat Exp ${record.sourceStatExp.joinToString("/")} becomes EVs ${q.evs.joinToString("/")} (total ${q.evs.sum()}) after the Gen 3 cap.\n")
        append("• Friendship ${q.friendship}; language #${q.language}; held item ${q.heldItem}; Ball #${q.ball}; met level ${q.metLevel}; met location #${q.metLocation}; destination-compatible origin #${q.originGame}.\n")
        append("• Gen 1 catch-rate byte ${record.catchRate} and fields without native PK3 representation are omitted.\n")
    }
    append("\nSpecies, nickname, OT, TID, EXP, level, move IDs, current PP, PP Ups and reviewed shiny state are retained. The original Gen 1 save remains unchanged. Exact Bank bytes remain until every ordered native PK3 slot, Pokédex mirror, section checksum and destination reopen verifies. PSE retains destination and per-record Bank recovery snapshots and restores both sides independently on failure.\n\n")
    append("There was no official Gen 1 or Gen 2 to Gen 3 transfer route. This is a PSE native-format conversion and does not claim an official trade or migration, encounter legality, legality certification or verified provenance. Choose one destination Box for the complete ordered batch, or Cancel to leave both sides unchanged.")
}

private fun showBankBatchDisclosureAndDestination(
    activity:Activity,
    reviewTitle:String,
    destinationTitle:String,
    disclosure:String,
    labels:Array<String>,
    onConvert:(Int)->Unit
) {
    fun showDestinationPicker(){
        var selectedTarget=0
        var consumed=false
        AlertDialog.Builder(activity).setTitle(destinationTitle)
            .setSingleChoiceItems(labels,selectedTarget){_,which->selectedTarget=which}
            .setNegativeButton("Cancel",null)
            .setPositiveButton("Convert"){_,_->
                if(!consumed&&selectedTarget in labels.indices){consumed=true;onConvert(selectedTarget)}
            }
            .show()
    }
    AlertDialog.Builder(activity).setTitle(reviewTitle)
        .setMessage(disclosure)
        .setNegativeButton("Cancel",null)
        .setPositiveButton("Choose destination"){_,_->showDestinationPicker()}
        .show()
}

internal fun showGen1ToGen7BatchDisclosureAndDestination(activity:Activity,count:Int,disclosure:String,labels:Array<String>,onConvert:(Int)->Unit)=
    showBankBatchDisclosureAndDestination(activity,"PSE Convert $count Gen 1 Pokémon → Gen 7","Choose Gen 7 destination",disclosure,labels,onConvert)

internal fun showGen1ToGen3BatchDisclosureAndDestination(activity:Activity,count:Int,disclosure:String,labels:Array<String>,onConvert:(Int)->Unit)=
    showBankBatchDisclosureAndDestination(activity,"PSE Convert $count Gen 1 Pokémon → Gen 3","Choose Gen 3 destination",disclosure,labels,onConvert)

internal data class Gen1ToGen4BatchDisclosure(
    val name:String,
    val dex:Int,
    val sourceLevel:Int,
    val sourceExperience:Long,
    val sourceMoves:IntArray,
    val sourcePp:IntArray,
    val ppUps:IntArray,
    val sourceStatExp:IntArray,
    val catchRate:Int,
    val converted:MainActivity.PokemonEntry
)

internal fun gen1ToGen4BatchDisclosure(records:List<Gen1ToGen4BatchDisclosure>):String=buildString {
    append("Exact disclosed native PK4 conversion effects for every selected record\n")
    append("No in-memory move Legalise edits are applied in this batch. Every material native-format change is shown below.\n")
    records.forEachIndexed{index,record->
        val q=record.converted
        append("\n${index+1}. ${record.name} → Gen 4 Pokédex #${record.dex}\n")
        for(slot in 0..3)append("• Move slot ${slot+1}: #${record.sourceMoves.getOrElse(slot){0}} • PP ${record.sourcePp.getOrElse(slot){0}} • PP Ups ${record.ppUps.getOrElse(slot){0}}\n")
        append("• Level ${record.sourceLevel}; EXP ${record.sourceExperience}; shiny ${q.shiny}; PID ${"%08X".format(q.pid)} carries nature #${q.nature}; SID becomes 0.\n")
        append("• DVs become IVs ${q.ivs.joinToString("/")}; Special supplies both special IVs. Stat Exp ${record.sourceStatExp.joinToString("/")} becomes EVs ${q.evs.joinToString("/")} (total ${q.evs.sum()}) after the Gen 4 cap.\n")
        append("• Destination-valid ability #${q.ability}, slot ${q.abilityNumber}; base friendship ${q.friendship}; language #${q.language}; held item ${q.heldItem}; Ball #${q.ball}; met level ${q.metLevel}; destination-compatible origin #${q.originGame}.\n")
        append("• Gen 1 catch-rate byte ${record.catchRate}, met and egg dates and locations, and fields without native PK4 representation are omitted or empty.\n")
    }
    append("\nSpecies, nickname, OT, TID, EXP, level, move IDs, current PP, PP Ups and reviewed shiny state are retained. The original Gen 1 save remains unchanged. Exact Bank bytes remain until every ordered native PK4 slot, Pokédex registration, active-storage checksum and destination reopen verifies. PSE retains destination and per-record Bank recovery snapshots and restores both sides independently on failure.\n\n")
    append("Nintendo provided no direct Gen 1 to Gen 4 route. This is a PSE native-format conversion and does not claim an official trade or migration, encounter legality, legality certification or verified provenance. Choose one destination Box for the complete ordered batch, or Cancel to leave both sides unchanged.")
}

internal fun showGen1ToGen4BatchDisclosureAndDestination(activity:Activity,count:Int,disclosure:String,labels:Array<String>,onConvert:(Int)->Unit)=
    showBankBatchDisclosureAndDestination(activity,"PSE Convert $count Gen 1 Pokémon → Gen 4","Choose Gen 4 destination",disclosure,labels,onConvert)

internal data class Gen1ToGen5BatchDisclosure(
    val name:String,
    val dex:Int,
    val sourceLevel:Int,
    val sourceExperience:Long,
    val sourceMoves:IntArray,
    val sourcePp:IntArray,
    val ppUps:IntArray,
    val sourceStatExp:IntArray,
    val catchRate:Int,
    val converted:MainActivity.PokemonEntry
)

internal fun gen1ToGen5BatchDisclosure(records:List<Gen1ToGen5BatchDisclosure>):String=buildString {
    append("Exact disclosed native PK5 conversion effects for every selected record\n")
    append("No in-memory move Legalise edits are applied in this batch. Every material native-format change is shown below.\n")
    records.forEachIndexed{index,record->
        val q=record.converted
        append("\n${index+1}. ${record.name} → Gen 5 Pokédex #${record.dex}\n")
        for(slot in 0..3)append("• Move slot ${slot+1}: #${record.sourceMoves.getOrElse(slot){0}} • PP ${record.sourcePp.getOrElse(slot){0}} • PP Ups ${record.ppUps.getOrElse(slot){0}}\n")
        append("• Level ${record.sourceLevel}; EXP ${record.sourceExperience}; shiny ${q.shiny}; PID ${"%08X".format(q.pid)} carries nature #${q.nature} and gender #${q.gender}; SID becomes 0.\n")
        append("• DVs become IVs ${q.ivs.joinToString("/")}; Special supplies both special IVs. Stat Exp ${record.sourceStatExp.joinToString("/")} becomes EVs ${q.evs.joinToString("/")} (total ${q.evs.sum()}) after the Gen 5 cap.\n")
        append("• Destination-valid ability #${q.ability}, slot ${q.abilityNumber}; base friendship ${q.friendship}; language #${q.language}; held item ${q.heldItem}; Ball #${q.ball}; met level ${q.metLevel}; destination-compatible origin #${q.originGame}.\n")
        append("• Gen 1 catch-rate byte ${record.catchRate}, met and egg dates and locations, and fields without native PK5 representation are omitted or empty.\n")
    }
    append("\nSpecies, nickname, OT, TID, EXP, level, move IDs, current PP, PP Ups and reviewed shiny state are retained. The original Gen 1 save remains unchanged. Exact Bank bytes remain until every ordered native PK5 slot, Pokédex registration, box and checksum-table validation and destination reopen verifies. PSE retains destination and per-record Bank recovery snapshots and restores both sides independently on failure.\n\n")
    append("Nintendo provided no direct Gen 1 to Gen 5 route. This is a PSE native-format conversion and does not claim an official trade or migration, encounter legality, legality certification or verified provenance. Choose one destination Box for the complete ordered batch, or Cancel to leave both sides unchanged.")
}

internal fun showGen1ToGen5BatchDisclosureAndDestination(activity:Activity,count:Int,disclosure:String,labels:Array<String>,onConvert:(Int)->Unit)=
    showBankBatchDisclosureAndDestination(activity,"PSE Convert $count Gen 1 Pokémon → Gen 5","Choose Gen 5 destination",disclosure,labels,onConvert)

internal data class Gen1ToGen6BatchDisclosure(
    val name:String,
    val dex:Int,
    val sourceLevel:Int,
    val sourceExperience:Long,
    val sourceMoves:IntArray,
    val sourcePp:IntArray,
    val ppUps:IntArray,
    val sourceStatExp:IntArray,
    val catchRate:Int,
    val encryptionConstant:Long,
    val currentHandler:String,
    val converted:MainActivity.PokemonEntry
)

internal fun gen1ToGen6BatchDisclosure(records:List<Gen1ToGen6BatchDisclosure>):String=buildString {
    append("Exact disclosed native PK6 conversion effects for every selected record\n")
    append("No in-memory move Legalise edits are applied in this batch. Every material native-format change is shown below.\n")
    records.forEachIndexed{index,record->
        val q=record.converted
        append("\n${index+1}. ${record.name} → Gen 6 Pokédex #${record.dex}\n")
        for(slot in 0..3)append("• Move slot ${slot+1}: #${record.sourceMoves.getOrElse(slot){0}} • PP ${record.sourcePp.getOrElse(slot){0}} • PP Ups ${record.ppUps.getOrElse(slot){0}}\n")
        append("• Level ${record.sourceLevel}; EXP ${record.sourceExperience}; shiny ${q.shiny}; EC ${"%08X".format(record.encryptionConstant)}; PID ${"%08X".format(q.pid)} carries nature #${q.nature} and gender #${q.gender}; SID becomes 0.\n")
        append("• DVs become IVs ${q.ivs.joinToString("/")}; Special supplies both special IVs. Stat Exp ${record.sourceStatExp.joinToString("/")} becomes EVs ${q.evs.joinToString("/")} (total ${q.evs.sum()}) after the Gen 6 per-stat and total caps.\n")
        append("• Destination-valid ability #${q.ability}, slot ${q.abilityNumber}; base friendship ${q.friendship}; language #${q.language}; held item ${q.heldItem}; Ball #${q.ball}; met level ${q.metLevel}; met location #${q.metLocation}; origin #${q.originGame}; conversion date ${q.metYear+2000}-${q.metMonth}-${q.metDay}.\n")
        append("• Destination trainer “${record.currentHandler}” becomes current handler. OT gender defaults to male. Gen 1 catch-rate byte ${record.catchRate}, egg and geographic data, relearn moves, ribbons, markings, Pokérus and fields without native PK6 representation are omitted or empty.\n")
    }
    append("\nSpecies, nickname, original OT, TID, EXP, level, move IDs, current PP, PP Ups and reviewed shiny state are retained. The original Gen 1 save remains unchanged. Exact Bank bytes remain until every ordered native PK6 slot, Pokédex registration, PC and Pokédex checksum and destination reopen verifies. PSE retains destination and per-record Bank recovery snapshots and restores both sides independently on failure.\n\n")
    append("Nintendo provided no direct Gen 1 to Gen 6 route. This is a PSE native-format conversion and does not claim an official trade or migration, encounter legality, legality certification or verified provenance. Choose one destination Box for the complete ordered batch, or Cancel to leave both sides unchanged.")
}

internal fun showGen1ToGen6BatchDisclosureAndDestination(activity:Activity,count:Int,disclosure:String,labels:Array<String>,onConvert:(Int)->Unit)=
    showBankBatchDisclosureAndDestination(activity,"PSE Convert $count Gen 1 Pokémon → Gen 6","Choose Gen 6 destination",disclosure,labels,onConvert)

internal fun createGen1ToGen4BatchRecovery(
    expected:List<ByteArray>,
    directory:File
):ExactBankRecoverySet {
    val recovery=ExactBankRecoverySet("PSE_G1ToG4_BatchRecovery_")
    expected.forEach{recovery.capture(it,directory)}
    require(recovery.matches())
    return recovery
}

internal fun gen1ToGen4BatchRecoveryFailureNotice(recovery:ExactBankRecoverySet?):String {
    val names=recovery?.retainedNames().orEmpty()
    return if(names.isEmpty())"" else "\n\nBank recovery snapshots: "+names
}

internal fun finishGen1ToGen4BatchRecovery(recovery:ExactBankRecoverySet?):String=
    if(recovery==null||recovery.cleanupExact())"" else
        "; one or more exact Bank recoveries retained for review"

internal fun gen1ToGen4BatchRecoveryMessage(
    banksRestored:Boolean,
    saveRestored:Boolean
):String=when {
    banksRestored&&saveRestored->"The exact Gen 4 destination and every selected Gen 1 Bank record were restored or kept and verified."
    banksRestored->"Every selected Gen 1 Bank record was restored, but destination restoration was not verified. Use the retained destination backup before editing again."
    saveRestored->"The exact Gen 4 destination was restored, but one or more Bank records were not verified. Keep every exact Gen 1 Bank recovery payload."
    else->"Automatic recovery could not be verified. Keep the retained destination backup and every exact Gen 1 Bank recovery payload for review."
}

internal fun sameGen1ToGen4BatchPk4(
    a:MainActivity.PokemonEntry,
    b:MainActivity.PokemonEntry
):Boolean=
    a.checksumValid&&b.checksumValid&&a.pid==b.pid&&a.species==b.species&&
        a.tid==b.tid&&a.sid==b.sid&&a.nickname==b.nickname&&a.otName==b.otName&&
        a.experience==b.experience&&a.ability==b.ability&&a.nature==b.nature&&
        a.shiny==b.shiny&&a.originGame==b.originGame&&a.ball==b.ball&&
        a.metLevel==b.metLevel&&a.language==b.language&&
        a.moves.contentEquals(b.moves)&&a.movePP.contentEquals(b.movePP)&&
        a.evs.contentEquals(b.evs)&&a.ivs.contentEquals(b.ivs)

internal fun requireGen1ToGen4BatchRecoveryBoundary(
    destinationMatches:Boolean,
    backupMatches:Boolean,
    recovery:ExactBankRecoverySet,
    sourcesMatch:Boolean=true,
    stage:Int
) {
    require(destinationMatches&&backupMatches&&recovery.matches()&&sourcesMatch) {
        when(stage) {
            0->"The destination, selected Bank records or retained recovery backup changed before writing."
            1->"The verified destination identity, data or retained backup changed before Bank cleanup."
            else->"The verified Gen 4 destination changed after Bank cleanup."
        }
    }
}

internal fun requireGen1ToGen4BatchRemovedPaths(
    removed:List<Pair<File,ByteArray>>,
    expectedCount:Int?=null,
    recovery:ExactBankRecoverySet?=null,
    stage:Int
) {
    val absent=exactBankPathsAbsent(removed.map{it.first})
    require(absent&&expectedCount?.let{removed.size==it}!=false&&recovery?.matches()!=false) {
        when(stage) {
            0->"An earlier removed Gen 1 Bank path reappeared before the next cleanup step."
            1->"A removed Gen 1 Bank path did not remain absent after cleanup."
            else->"The verified Gen 1 removed Bank batch changed after cleanup."
        }
    }
}

internal data class BuiltGen1ToGen4Pk4(
    val encrypted:ByteArray,
    val nature:Int,
    val shiny:Boolean,
    val evs:IntArray,
    val ivs:IntArray,
    val nickname:String,
    val originGame:Int
)

private fun writeGen1ToGen4U16(data:ByteArray,offset:Int,value:Int) {
    data[offset]=(value and 0xFF).toByte()
    data[offset+1]=((value ushr 8) and 0xFF).toByte()
}

private fun writeGen1ToGen4U32(data:ByteArray,offset:Int,value:Long) {
    data[offset]=(value and 0xFF).toByte()
    data[offset+1]=((value ushr 8) and 0xFF).toByte()
    data[offset+2]=((value ushr 16) and 0xFF).toByte()
    data[offset+3]=((value ushr 24) and 0xFF).toByte()
}

internal fun buildGen1ToGen4Pk4Bytes(
    bankBytes:ByteArray,
    source:MainActivity.Gen1Pokemon,
    expectedBankSize:Int,
    baseFriendship:Int,
    abilityId:Int,
    dex:Int,
    pid:Long,
    nickname:String,
    originGame:Int,
    writeString:(ByteArray,Int,Int,String)->Unit,
    encrypt:(ByteArray)->ByteArray
):BuiltGen1ToGen4Pk4 {
    require(bankBytes.size==expectedBankSize){"The preserved Gen 1 Bank record has an unexpected size."}
    require(source.movePpUps.all{it in 0..3}){"The Gen 1 PP-Up values could not be represented safely."}
    require((0..3).all{i->source.moves[i]!=0||(source.movePP[i]==0&&source.movePpUps[i]==0)}){"An empty Gen 1 move slot contains PP or PP-Up data that cannot be preserved."}
    val out=ByteArray(136);val nature=(source.experience%25L).toInt()
    val shiny=source.dvs[2]==10&&source.dvs[3]==10&&source.dvs[4]==10&&source.dvs[1] in setOf(2,3,6,7,10,11,14,15)
    writeGen1ToGen4U32(out,0,pid);writeGen1ToGen4U16(out,0x08,dex);writeGen1ToGen4U16(out,0x0A,0);writeGen1ToGen4U16(out,0x0C,source.tid);writeGen1ToGen4U16(out,0x0E,0);writeGen1ToGen4U32(out,0x10,source.experience)
    out[0x14]=baseFriendship.toByte();out[0x15]=abilityId.toByte();out[0x17]=2
    val ev=intArrayOf((source.statExp[0]/257).coerceIn(0,255),(source.statExp[1]/257).coerceIn(0,255),(source.statExp[2]/257).coerceIn(0,255),(source.statExp[3]/257).coerceIn(0,255),(source.statExp[4]/257).coerceIn(0,255),(source.statExp[4]/257).coerceIn(0,255))
    var total=ev.sum();while(total>510){val i=ev.indices.maxByOrNull{ev[it]}?:0;if(ev[i]==0)break;ev[i]--;total--}
    for(i in 0..5)out[0x18+i]=ev[i].toByte()
    for(i in 0..3){writeGen1ToGen4U16(out,0x28+i*2,source.moves[i].coerceIn(0,467));out[0x30+i]=source.movePP[i].coerceIn(0,63).toByte();out[0x34+i]=source.movePpUps[i].toByte()}
    val iv=intArrayOf(source.dvs[0],source.dvs[1],source.dvs[2],source.dvs[3],source.dvs[4],source.dvs[4]).map{(it*2).coerceIn(0,31)}.toIntArray()
    var ivw=0L;for(i in 0..5)ivw=ivw or ((iv[i].toLong() and 31L) shl(i*5));writeGen1ToGen4U32(out,0x38,ivw)
    writeString(out,0x48,22,nickname);out[0x5F]=originGame.toByte();writeString(out,0x68,16,source.otName);out[0x83]=4;out[0x84]=source.level.coerceIn(1,100).toByte()
    return BuiltGen1ToGen4Pk4(encrypt(out),nature,shiny,ev,iv,nickname,originGame)
}

internal fun verifyGen1ToGen4Pk4Bytes(
    built:BuiltGen1ToGen4Pk4,
    source:MainActivity.Gen1Pokemon,
    converted:MainActivity.PokemonEntry?,
    dex:Int,
    baseFriendship:Int,
    abilityId:Int,
    ppUps:IntArray
):ByteArray {
    val q=converted?:error("The converted PK4 could not be parsed.")
    require(q.checksumValid&&q.species==dex&&q.tid==source.tid&&q.sid==0&&q.nickname==built.nickname&&q.otName==source.otName&&q.experience==source.experience&&q.nature==built.nature&&q.shiny==built.shiny&&q.ability==abilityId&&q.friendship==baseFriendship&&q.language==2&&q.heldItem==0&&q.ball==4&&q.metLevel==source.level.coerceIn(1,100)&&q.originGame==built.originGame&&q.moves.contentEquals(source.moves)&&q.movePP.contentEquals(source.movePP)&&ppUps.contentEquals(source.movePpUps)&&q.evs.contentEquals(built.evs)&&q.ivs.contentEquals(built.ivs)){"The converted PK4 failed identity or converted-field verification."}
    return built.encrypted
}

internal data class BuiltGen1ToGen5Pk5(
    val encrypted:ByteArray,
    val nature:Int,
    val shiny:Boolean,
    val gender:Int,
    val evs:IntArray,
    val ivs:IntArray,
    val nickname:String,
    val originGame:Int
)

internal fun gen1ToGen5GenderForRate(source:MainActivity.Gen1Pokemon,rate:Int):Int {
    if(rate<0)return 2
    if(rate<=0)return 0
    if(rate>=8)return 1
    return if((source.dvs[1]*16)<rate*32)1 else 0
}

internal fun buildGen1ToGen5Pk5Bytes(
    bankBytes:ByteArray,
    source:MainActivity.Gen1Pokemon,
    expectedBankSize:Int,
    baseFriendship:Int,
    abilityId:Int,
    dex:Int,
    pid:Long,
    gender:Int,
    nickname:String,
    originGame:Int,
    writeString:(ByteArray,Int,Int,String,Int)->Unit,
    encrypt:(ByteArray)->ByteArray
):BuiltGen1ToGen5Pk5 {
    require(bankBytes.size==expectedBankSize){"The preserved Gen 1 Bank record has an unexpected size."}
    require(source.movePpUps.all{it in 0..3}){"The Gen 1 PP-Up values could not be represented safely."}
    require((0..3).all{i->source.moves[i]!=0||(source.movePP[i]==0&&source.movePpUps[i]==0)}){"An empty Gen 1 move slot contains PP or PP-Up data that cannot be preserved."}
    val out=ByteArray(136);val nature=(source.experience%25L).toInt()
    val shiny=source.dvs[2]==10&&source.dvs[3]==10&&source.dvs[4]==10&&source.dvs[1] in setOf(2,3,6,7,10,11,14,15)
    writeGen1ToGen4U32(out,0,pid);writeGen1ToGen4U16(out,0x08,dex);writeGen1ToGen4U16(out,0x0C,source.tid);writeGen1ToGen4U16(out,0x0E,0);writeGen1ToGen4U32(out,0x10,source.experience)
    out[0x14]=baseFriendship.toByte();out[0x15]=abilityId.toByte();out[0x17]=2
    val ev=intArrayOf((source.statExp[0]/257).coerceIn(0,255),(source.statExp[1]/257).coerceIn(0,255),(source.statExp[2]/257).coerceIn(0,255),(source.statExp[3]/257).coerceIn(0,255),(source.statExp[4]/257).coerceIn(0,255),(source.statExp[4]/257).coerceIn(0,255))
    var total=ev.sum();while(total>510){val i=ev.indices.maxByOrNull{ev[it]}?:0;if(ev[i]==0)break;ev[i]--;total--}
    for(i in 0..5)out[0x18+i]=ev[i].toByte()
    for(i in 0..3){writeGen1ToGen4U16(out,0x28+i*2,source.moves[i].coerceIn(0,467));out[0x30+i]=source.movePP[i].coerceIn(0,63).toByte();out[0x34+i]=source.movePpUps[i].toByte()}
    val iv=intArrayOf(source.dvs[0],source.dvs[1],source.dvs[2],source.dvs[3],source.dvs[4],source.dvs[4]).map{(it*2).coerceIn(0,31)}.toIntArray()
    var ivw=0L;for(i in 0..5)ivw=ivw or ((iv[i].toLong() and 31L) shl(i*5));writeGen1ToGen4U32(out,0x38,ivw)
    out[0x40]=((gender and 3) shl 1).toByte();out[0x41]=nature.toByte();out[0x42]=0
    writeString(out,0x48,22,nickname,10);out[0x5F]=originGame.toByte();writeString(out,0x68,16,source.otName,7);out[0x83]=4;out[0x84]=source.level.coerceIn(1,100).toByte()
    return BuiltGen1ToGen5Pk5(encrypt(out),nature,shiny,gender,ev,iv,nickname,originGame)
}

internal fun verifyGen1ToGen5Pk5Bytes(
    built:BuiltGen1ToGen5Pk5,
    source:MainActivity.Gen1Pokemon,
    converted:MainActivity.PokemonEntry?,
    dex:Int,
    baseFriendship:Int,
    abilityId:Int,
    ppUps:IntArray
):ByteArray {
    val q=converted?:error("The converted PK5 could not be parsed.")
    require(q.checksumValid&&q.species==dex&&q.tid==source.tid&&q.sid==0&&q.nickname==built.nickname&&q.otName==source.otName&&q.experience==source.experience&&q.ability==abilityId&&q.abilityNumber==1&&q.gender==built.gender&&q.nature==built.nature&&q.shiny==built.shiny&&q.friendship==baseFriendship&&q.language==2&&q.heldItem==0&&q.ball==4&&q.metLevel==source.level.coerceIn(1,100)&&q.originGame==built.originGame&&q.moves.contentEquals(source.moves)&&q.movePP.contentEquals(source.movePP)&&ppUps.contentEquals(source.movePpUps)&&q.evs.contentEquals(built.evs)&&q.ivs.contentEquals(built.ivs)){"The converted PK5 failed identity or converted-field verification."}
    return built.encrypted
}

private fun gen1ToGen5Crc16Ccitt(data:ByteArray,start:Int,endExclusive:Int):Int {
    var crc=0xFFFF
    val end=endExclusive.coerceAtMost(data.size)
    var i=start.coerceAtLeast(0)
    while(i<end) {
        crc=crc xor ((data[i].toInt() and 0xFF) shl 8)
        repeat(8) {
            crc=if((crc and 0x8000)!=0) ((crc shl 1) xor 0x1021) and 0xFFFF
            else (crc shl 1) and 0xFFFF
        }
        i++
    }
    return crc and 0xFFFF
}

private fun writeGen1ToGen5U16(data:ByteArray,offset:Int,value:Int) {
    if(offset<0||offset+1>=data.size)return
    data[offset]=(value and 0xFF).toByte()
    data[offset+1]=((value ushr 8) and 0xFF).toByte()
}

internal fun gen5PokedexBlock(profile:MainActivity.Gen5Profile):Triple<Int,Int,Int> {
    val length=if(profile.sequel)0x04DC else 0x04D4
    val local=profile.pokedexOffset+length+2
    val mirror=if(profile.sequel)0x25F6C else 0x23F6E
    return Triple(length,local,mirror)
}

internal fun registerGen1ToGen5Pokedex(
    save:ByteArray,
    profile:MainActivity.Gen5Profile,
    pokemon:MainActivity.PokemonEntry
) {
    val dex=pokemon.species
    require(dex in 1..649)
    val bit=dex-1
    val mask=1 shl(bit and 7)
    val byte=bit/8
    val region=(if(pokemon.shiny)2 else 0) or (pokemon.gender and 1)
    val base=profile.pokedexOffset
    val caught=base+0x08+byte
    val seen=base+0x5C+region*0x54+byte
    val displayedRegions=(0..3).map { base+0x1AC+it*0x54+byte }
    for(offset in listOf(caught,seen)) {
        require(offset in save.indices)
        save[offset]=(save[offset].toInt() or mask).toByte()
    }
    if(displayedRegions.none { (save[it].toInt() and mask)!=0 }) {
        val offset=base+0x1AC+region*0x54+byte
        save[offset]=(save[offset].toInt() or mask).toByte()
    }
    if(dex<=493) {
        val languageBase=base+(if(profile.sequel)0x328 else 0x320)
        val languageBit=bit*7+1
        val offset=languageBase+languageBit/8
        save[offset]=(save[offset].toInt() or (1 shl(languageBit and 7))).toByte()
    }
    val length=if(profile.sequel)0x04DC else 0x04D4
    val local=profile.pokedexOffset+length+2
    val mirror=if(profile.sequel)0x25F6C else 0x23F6E
    val pokedexCrc=gen1ToGen5Crc16Ccitt(save,base,base+length)
    writeGen1ToGen5U16(save,local,pokedexCrc)
    writeGen1ToGen5U16(save,mirror,pokedexCrc)
    val tableCrc=gen1ToGen5Crc16Ccitt(
        save,
        profile.checksumTable,
        profile.checksumTable+profile.checksumTableLength
    )
    writeGen1ToGen5U16(save,profile.checksumBlockChecksumOffset,tableCrc)
}

internal fun gen1ToGen5DexRegistered(
    save:ByteArray,
    profile:MainActivity.Gen5Profile,
    pokemon:MainActivity.PokemonEntry
):Boolean {
    val bit=pokemon.species-1
    val mask=1 shl(bit and 7)
    val byte=bit/8
    val region=(if(pokemon.shiny)2 else 0) or (pokemon.gender and 1)
    val base=profile.pokedexOffset
    return (save[base+0x08+byte].toInt() and mask)!=0&&
        (save[base+0x5C+region*0x54+byte].toInt() and mask)!=0&&
        (0..3).any { (save[base+0x1AC+it*0x54+byte].toInt() and mask)!=0 }
}

internal fun gen5DestinationSlotIsStructurallyEmptyBytes(
    data:ByteArray,
    global:Int,
    parse:(ByteArray)->MainActivity.PokemonEntry?
):Boolean {
    if(global !in 0 until 720)return false
    val offset=0x00400+(global/30)*0x1000+(global%30)*136
    if(offset<0||offset+136>data.size)return false
    val raw=data.copyOfRange(offset,offset+136)
    return raw.all { it==0.toByte() }&&parse(raw)==null
}

internal fun parsePk6Bytes(
    data:ByteArray,
    offset:Int,
    size:Int,
    party:Boolean,
    maxSpecies:Int,
    storedSize:Int
):MainActivity.PokemonEntry? {
    if(offset<0||offset+size>data.size)return null
    val raw=data.copyOfRange(offset,offset+size)
    if(raw.all { it.toInt()==0 })return null
    val pk=decryptPk6Bytes(raw,storedSize)
    val species=readPk6U16(pk,0x08)
    if(species !in 1..maxSpecies)return null

    val heldItem=readPk6U16(pk,0x0A)
    val tid=readPk6U16(pk,0x0C)
    val sid=readPk6U16(pk,0x0E)
    val experience=readPk6U32(pk,0x10)
    val ability=pk[0x14].toInt() and 0xFF
    val abilityNumber=pk[0x15].toInt() and 0x07
    val pid=readPk6U32(pk,0x18)
    val nature=pk[0x1C].toInt() and 0xFF
    val genderForm=pk[0x1D].toInt() and 0xFF
    val gender=(genderForm ushr 1) and 0x3
    val form=genderForm ushr 3
    val evs=intArrayOf(
        pk[0x1E].toInt() and 0xFF,
        pk[0x1F].toInt() and 0xFF,
        pk[0x20].toInt() and 0xFF,
        pk[0x21].toInt() and 0xFF,
        pk[0x22].toInt() and 0xFF,
        pk[0x23].toInt() and 0xFF
    )
    val pokerusState=pk[0x2B].toInt() and 0xFF
    val pokerusDays=pokerusState and 0xF
    val pokerusStrain=pokerusState ushr 4
    val nickname=readPk6String(pk,0x40,26)
    val moves=intArrayOf(
        readPk6U16(pk,0x5A),readPk6U16(pk,0x5C),readPk6U16(pk,0x5E),readPk6U16(pk,0x60)
    )
    val movePP=intArrayOf(
        pk[0x62].toInt() and 0xFF,pk[0x63].toInt() and 0xFF,
        pk[0x64].toInt() and 0xFF,pk[0x65].toInt() and 0xFF
    )
    val iv32=readPk6U32(pk,0x74)
    val ivs=intArrayOf(
        ((iv32 ushr 0) and 0x1F).toInt(),
        ((iv32 ushr 5) and 0x1F).toInt(),
        ((iv32 ushr 10) and 0x1F).toInt(),
        ((iv32 ushr 15) and 0x1F).toInt(),
        ((iv32 ushr 20) and 0x1F).toInt(),
        ((iv32 ushr 25) and 0x1F).toInt()
    )
    val isEgg=(iv32 and 0x40000000L)!=0L
    val isNicknamed=(iv32 and 0x80000000L)!=0L
    val currentHandler=pk[0x93].toInt() and 0xFF
    val friendship=if(currentHandler==0)pk[0xCA].toInt() and 0xFF else pk[0xA2].toInt() and 0xFF
    val otName=readPk6String(pk,0xB0,26)
    val language=pk[0xE3].toInt() and 0xFF
    val markingValue=if(maxSpecies<=721)pk[0x2A].toInt() and 0xFF else readPk6U16(pk,0x16)
    val fatefulEncounter=(pk[0x1D].toInt() and 0x01)!=0
    val relearnMoves=intArrayOf(
        readPk6U16(pk,0x6A),readPk6U16(pk,0x6C),readPk6U16(pk,0x6E),readPk6U16(pk,0x70)
    )
    val eggYear=pk[0xD1].toInt() and 0xFF
    val eggMonth=pk[0xD2].toInt() and 0xFF
    val eggDay=pk[0xD3].toInt() and 0xFF
    val metYear=pk[0xD4].toInt() and 0xFF
    val metMonth=pk[0xD5].toInt() and 0xFF
    val metDay=pk[0xD6].toInt() and 0xFF
    val eggLocation=readPk6U16(pk,0xD8)
    val metLocation=readPk6U16(pk,0xDA)
    val ball=pk[0xDC].toInt() and 0xFF
    val metLevelGender=pk[0xDD].toInt() and 0xFF
    val metLevel=metLevelGender and 0x7F
    val otGender=(metLevelGender ushr 7) and 1
    val hyperTrainFlags=pk[0xDE].toInt() and 0xFF
    val originGame=pk[0xDF].toInt() and 0xFF
    val country=pk[0xE0].toInt() and 0xFF
    val region=pk[0xE1].toInt() and 0xFF
    val consoleRegion=pk[0xE2].toInt() and 0xFF

    val expectedChecksum=readPk6U16(pk,0x06)
    var calc=0
    var pos=0x08
    while(pos+1<storedSize) {
        calc=(calc+readPk6U16(pk,pos)) and 0xFFFF
        pos+=2
    }
    val level=if(party&&pk.size>0xEC)pk[0xEC].toInt() and 0xFF else null
    val shinyValue=tid xor sid xor (pid.toInt() and 0xFFFF) xor ((pid.toInt() ushr 16) and 0xFFFF)
    val shiny=shinyValue<16

    return MainActivity.PokemonEntry(
        species,nickname,isNicknamed,level,calc==expectedChecksum,
        heldItem,tid,sid,experience,ability,abilityNumber,pid,nature,gender,form,
        evs,moves,movePP,ivs,isEgg,otName,friendship,currentHandler,
        pokerusDays,pokerusStrain,shiny,language,markingValue,
        fatefulEncounter,relearnMoves,eggLocation,metLocation,ball,metLevel,otGender,
        originGame,country,region,consoleRegion,eggYear,eggMonth,eggDay,
        metYear,metMonth,metDay,hyperTrainFlags
    )
}

private const val PSE_PK6_BLOCK_SIZE=56

private val PSE_PK6_BLOCK_POSITION_INVERT=intArrayOf(
    0,1,2,4,3,5,6,7,12,18,13,19,8,10,14,20,
    16,22,9,11,15,21,17,23,0,1,2,4,3,5,6,7
)

private val PSE_PK6_BLOCK_POSITION=intArrayOf(
    0,1,2,3,0,1,3,2,0,2,1,3,0,3,1,2,
    0,2,3,1,0,3,2,1,1,0,2,3,1,0,3,2,
    2,0,1,3,3,0,1,2,2,0,3,1,3,0,2,1,
    1,2,0,3,1,3,0,2,2,1,0,3,3,1,0,2,
    2,3,0,1,3,2,0,1,1,2,3,0,1,3,2,0,
    2,1,3,0,3,1,2,0,2,3,1,0,3,2,1,0,
    0,1,2,3,0,1,3,2,0,2,1,3,0,3,1,2,
    0,2,3,1,0,3,2,1,1,0,2,3,1,0,3,2
)

private fun readPk6U16(data:ByteArray,offset:Int):Int {
    if(offset<0||offset+1>=data.size)return 0
    return (data[offset].toInt() and 0xFF) or ((data[offset+1].toInt() and 0xFF) shl 8)
}

private fun readPk6U32(data:ByteArray,offset:Int):Long {
    if(offset<0||offset+3>=data.size)return 0
    return (data[offset].toLong() and 0xFF) or
        ((data[offset+1].toLong() and 0xFF) shl 8) or
        ((data[offset+2].toLong() and 0xFF) shl 16) or
        ((data[offset+3].toLong() and 0xFF) shl 24)
}

private fun readPk6String(data:ByteArray,offset:Int,byteLength:Int):String {
    val sb=StringBuilder()
    var p=offset
    val end=minOf(offset+byteLength,data.size)
    while(p+1<end) {
        val value=readPk6U16(data,p)
        if(value==0||value==0xFFFF)break
        if(value in 0xD800..0xDFFF)sb.append('�') else sb.append(value.toChar())
        p+=2
    }
    return sb.toString().trimEnd('\u0000')
}

private fun exactPk6StringField(
    data:ByteArray,offset:Int,byteLength:Int,value:String
):Boolean {
    if(offset<0||byteLength<2||offset+byteLength>data.size||value.length>byteLength/2-1)return false
    for(i in 0 until byteLength/2) {
        val expected=if(i<value.length)value[i].code else 0
        if(readPk6U16(data,offset+i*2)!=expected)return false
    }
    return true
}

private fun cryptPk6Bytes(data:ByteArray,start:Int,end:Int,initialSeed:Long) {
    var seed=initialSeed
    var p=start
    while(p+1<end) {
        seed=(0x41C64E6DL*seed+0x6073L) and 0xFFFFFFFFL
        val xor=((seed ushr 16) and 0xFFFF).toInt()
        val value=readPk6U16(data,p) xor xor
        data[p]=(value and 0xFF).toByte()
        data[p+1]=((value ushr 8) and 0xFF).toByte()
        p+=2
    }
}

private fun swapPk6ByteBlocks(data:ByteArray,a:Int,b:Int) {
    for(i in 0 until PSE_PK6_BLOCK_SIZE) {
        val t=data[a+i]
        data[a+i]=data[b+i]
        data[b+i]=t
    }
}

private fun shufflePk6Bytes(data:ByteArray,start:Int,sv:Int) {
    if(sv==0)return
    val base=sv*4
    val perm=intArrayOf(0,1,2,3)
    val slotOf=intArrayOf(0,1,2,3)
    for(i in 0 until 3) {
        val desired=PSE_PK6_BLOCK_POSITION[base+i]
        val j=slotOf[desired]
        if(j==i)continue
        swapPk6ByteBlocks(data,start+i*PSE_PK6_BLOCK_SIZE,start+j*PSE_PK6_BLOCK_SIZE)
        val blockAtI=perm[i]
        perm[j]=blockAtI
        slotOf[blockAtI]=j
    }
}

internal fun decryptPk6Bytes(input:ByteArray,storedSize:Int):ByteArray {
    val data=input.copyOf()
    if(data.size<storedSize)return data
    val encrypted=readPk6U16(data,0xC8)!=0||readPk6U16(data,0x58)!=0
    if(!encrypted)return data
    val ec=readPk6U32(data,0) and 0xFFFFFFFFL
    cryptPk6Bytes(data,0x08,storedSize,ec)
    if(data.size>storedSize)cryptPk6Bytes(data,storedSize,data.size,ec)
    shufflePk6Bytes(data,0x08,((ec ushr 13) and 31).toInt())
    return data
}

internal fun updatePk6ChecksumBytes(pk:ByteArray,storedSize:Int) {
    var sum=0
    var pos=0x08
    while(pos+1<storedSize) {
        sum=(sum+readPk6U16(pk,pos)) and 0xFFFF
        pos+=2
    }
    if(0x07<pk.size) {
        pk[0x06]=(sum and 0xFF).toByte()
        pk[0x07]=((sum ushr 8) and 0xFF).toByte()
    }
}

internal fun encryptPk6Bytes(decrypted:ByteArray,storedSize:Int):ByteArray {
    val data=decrypted.copyOf()
    if(data.size<storedSize)return data
    val ec=readPk6U32(data,0) and 0xFFFFFFFFL
    val sv=((ec ushr 13) and 31).toInt()
    shufflePk6Bytes(data,0x08,PSE_PK6_BLOCK_POSITION_INVERT[sv])
    cryptPk6Bytes(data,0x08,storedSize,ec)
    if(data.size>storedSize)cryptPk6Bytes(data,storedSize,data.size,ec)
    return data
}

internal data class BuiltGen3ToGen7Pk7(
    val encrypted:ByteArray,
    val encryptionConstant:Long,
    val pid:Long,
    val customNickname:Boolean,
    val expectedNickname:String,
    val expectedMoves:IntArray,
    val expectedMovePp:IntArray,
    val expectedEvs:IntArray,
    val expectedIvs:IntArray,
    val expectedGender:Int,
    val trainerName:String,
    val baseFriendship:Int,
    val abilityId:Int,
    val expectedMarkings:Int,
    val handlerGender:Int,
    val metYear:Int,
    val metMonth:Int,
    val metDay:Int
)

internal fun buildGen3ToGen7Pk7Bytes(
    source:MainActivity.PokemonEntry,
    trainerName:String,
    trainerGender:String,
    speciesName:String,
    baseFriendship:Int,
    genderRate:Int,
    abilityId:Int,
    ppUps:IntArray,
    storedSize:Int,
    randomU32:(java.security.SecureRandom)->Long,
    forceShinyState:(Long,Int,Int,Boolean)->Long,
    transferGender:(MainActivity.PokemonEntry,Int)->Int,
    writeString:(ByteArray,Int,Int,String)->Unit,
    updateChecksum:(ByteArray)->Unit,
    encrypt:(ByteArray)->ByteArray
):BuiltGen3ToGen7Pk7 {
    require(source.moves.size==4){
        "The source Generation 3 move array does not contain exactly four native slots."
    }
    require(ppUps.size==4&&ppUps.all { it in 0..3 }&&
        (0..3).all { source.moves[it]!=0||ppUps[it]==0 }){
        "The source PP-Up array cannot be preserved as exactly four native slots."
    }
    require(source.movePP.size==4&&source.movePP.all { it in 0..64 }&&
        (0..3).all { source.moves[it]!=0||source.movePP[it]==0 }){
        "The source current-PP array cannot be preserved as exactly four native slots."
    }
    require(source.abilityNumber in 1..2){
        "The reviewed Generation 3 ability slot cannot be represented exactly."
    }
    require(source.metLevel in 0..100){
        "The source Generation 3 met level is outside the native 0–100 range."
    }
    require(source.nature in 0..24){
        "The source Generation 3 nature is outside the native 0–24 range."
    }
    require(source.evs.size==6&&source.evs.all{it in 0..255}){
        "The source Generation 3 EV bytes are incomplete or outside the native 0–255 range."
    }
    require(source.ivs.size==6&&source.ivs.all{it in 0..31}){
        "The source Generation 3 IV values are incomplete or outside the native 0–31 range."
    }
    require(source.friendship in 0..255){
        "The source Generation 3 friendship is outside the native 0–255 range."
    }
    require(source.pokerusStrain in 0..15&&source.pokerusDays in 0..15){
        "The source Generation 3 Pokérus fields are outside their native four-bit ranges."
    }
    require(source.otGender in 0..1){
        "The source Generation 3 Original Trainer gender is outside the native one-bit range."
    }
    require(trainerGender.equals("Male",true)||trainerGender.equals("Female",true)){
        "PSE could not represent the loaded Generation 7 trainer gender exactly."
    }
    val pk=ByteArray(storedSize)
    val encryptionConstant=randomU32(java.security.SecureRandom())
    writeGen1ToGen4U32(pk,0x00,encryptionConstant)
    writeGen1ToGen4U16(pk,0x04,0)
    writeGen1ToGen4U16(pk,0x08,source.species)
    writeGen1ToGen4U16(pk,0x0A,0)
    writeGen1ToGen4U16(pk,0x0C,source.tid)
    writeGen1ToGen4U16(pk,0x0E,source.sid)
    writeGen1ToGen4U32(pk,0x10,source.experience)
    pk[0x14]=abilityId.toByte()
    pk[0x15]=source.abilityNumber.toByte()
    require(source.markingValue in 0..0x0F){"The source Generation 3 markings cannot be represented safely."}
    var expectedMarkings=0
    for(i in 0..3)if(((source.markingValue ushr i) and 1)!=0)expectedMarkings=expectedMarkings or (1 shl(i*2))
    writeGen1ToGen4U16(pk,0x16,expectedMarkings)
    val pid=forceShinyState(source.pid,source.tid,source.sid,source.shiny)
    writeGen1ToGen4U32(pk,0x18,pid)
    pk[0x1C]=source.nature.toByte()
    val expectedGender=transferGender(source,genderRate)
    pk[0x1D]=(((expectedGender and 3) shl 1) or
        (if(source.fatefulEncounter)1 else 0)).toByte()
    val expectedEvs=source.evs.copyOf()
    for(i in 0 until 6)pk[0x1E+i]=expectedEvs[i].toByte()
    pk[0x2B]=((source.pokerusStrain shl 4) or source.pokerusDays).toByte()
    val custom=source.nickname.isNotBlank()&&!source.nickname.equals(speciesName,true)
    val expectedNickname=if(source.nickname.isBlank())speciesName else source.nickname
    writeString(pk,0x40,26,expectedNickname)
    val expectedMoves=source.moves.copyOf()
    val expectedMovePp=source.movePP.copyOf()
    for(i in 0..3) {
        val move=expectedMoves[i]
        writeGen1ToGen4U16(pk,0x5A+i*2,move)
        pk[0x62+i]=expectedMovePp[i].toByte()
        pk[0x66+i]=if(move==0)0 else ppUps[i].toByte()
    }
    val expectedIvs=source.ivs.copyOf()
    var ivWord=0L
    for(i in 0..5)ivWord=ivWord or ((expectedIvs[i].toLong() and 31L) shl(i*5))
    if(custom)ivWord=ivWord or 0x80000000L
    writeGen1ToGen4U32(pk,0x74,ivWord)
    writeString(pk,0x78,26,trainerName)
    val handlerGender=if(trainerGender.equals("Female",true))1 else 0
    pk[0x92]=handlerGender.toByte()
    pk[0x93]=1
    pk[0xA2]=baseFriendship.toByte()
    writeString(pk,0xB0,26,source.otName)
    pk[0xCA]=source.friendship.toByte()
    val calendar=java.util.Calendar.getInstance()
    val metYear=(calendar.get(java.util.Calendar.YEAR)-2000).coerceIn(0,255)
    val metMonth=calendar.get(java.util.Calendar.MONTH)+1
    val metDay=calendar.get(java.util.Calendar.DAY_OF_MONTH)
    pk[0xD4]=metYear.toByte()
    pk[0xD5]=metMonth.toByte()
    pk[0xD6]=metDay.toByte()
    writeGen1ToGen4U16(pk,0xD8,0)
    writeGen1ToGen4U16(pk,0xDA,30001)
    pk[0xDC]=source.ball.toByte()
    pk[0xDD]=(source.metLevel or (source.otGender shl 7)).toByte()
    pk[0xDE]=0
    pk[0xDF]=source.originGame.toByte()
    pk[0xE0]=0
    pk[0xE1]=0
    pk[0xE2]=0
    pk[0xE3]=source.language.toByte()
    updateChecksum(pk)
    return BuiltGen3ToGen7Pk7(
        encrypt(pk),encryptionConstant,pid,custom,expectedNickname,expectedMoves,expectedMovePp,
        expectedEvs,expectedIvs,expectedGender,trainerName,baseFriendship,
        abilityId,expectedMarkings,handlerGender,metYear,metMonth,metDay
    )
}

private fun gen3ToGen7Pk7Mismatch(
    built:BuiltGen3ToGen7Pk7,
    source:MainActivity.PokemonEntry,
    pokemon:MainActivity.PokemonEntry,
    handlerName:String,
    verifiedRaw:ByteArray,
    ppUps:IntArray
):String? {
    if(verifiedRaw.size!=built.encrypted.size||verifiedRaw.size<=0xE3)
        return "decrypted PK7 metadata length"
    val pid=readPk6U32(verifiedRaw,0x18)
    val shiny=(source.tid xor source.sid xor (pid.toInt() and 0xFFFF) xor
        ((pid.toInt() ushr 16) and 0xFFFF))<16
    val genderForm=verifiedRaw[0x1D].toInt() and 0xFF
    val ivWord=readPk6U32(verifiedRaw,0x74)
    val moves=IntArray(4){readPk6U16(verifiedRaw,0x5A+it*2)}
    val movePp=IntArray(4){verifiedRaw[0x62+it].toInt() and 0xFF}
    val nativePpUps=IntArray(4){verifiedRaw[0x66+it].toInt() and 0xFF}
    val evs=IntArray(6){verifiedRaw[0x1E+it].toInt() and 0xFF}
    val ivs=IntArray(6){((ivWord ushr (it*5)) and 31L).toInt()}
    var checksum=0
    var checksumOffset=0x08
    while(checksumOffset+1<verifiedRaw.size) {
        checksum=(checksum+readPk6U16(verifiedRaw,checksumOffset)) and 0xFFFF
        checksumOffset+=2
    }
    return when {
        !pokemon.checksumValid||readPk6U16(verifiedRaw,0x06)!=checksum->"PK7 checksum"
        readPk6U32(verifiedRaw,0x00)!=built.encryptionConstant->"Encryption Constant"
        readPk6U16(verifiedRaw,0x04)!=0->"sanity field"
        readPk6U16(verifiedRaw,0x08)!=source.species->"species"
        readPk6U16(verifiedRaw,0x0A)!=0->"held item"
        readPk6U16(verifiedRaw,0x0C)!=source.tid->"Trainer ID"
        readPk6U16(verifiedRaw,0x0E)!=source.sid->"Secret ID"
        shiny!=source.shiny->"shiny state"
        readPk6U32(verifiedRaw,0x10)!=source.experience->"experience"
        (verifiedRaw[0x14].toInt() and 0xFF)!=built.abilityId->"ability"
        (verifiedRaw[0x15].toInt() and 0xFF)!=source.abilityNumber->"ability slot"
        readPk6U16(verifiedRaw,0x16)!=built.expectedMarkings||
            pokemon.markingValue!=built.expectedMarkings->"markings"
        (verifiedRaw[0x2A].toInt() and 0xFF)!=0->"legacy markings byte"
        pid!=built.pid->"PID"
        (verifiedRaw[0x1C].toInt() and 0xFF)!=source.nature->"nature"
        ((genderForm ushr 1) and 3)!=built.expectedGender->"gender"
        (genderForm ushr 3)!=0->"form"
        (genderForm and 1)!=(if(source.fatefulEncounter)1 else 0)||
            pokemon.fatefulEncounter!=source.fatefulEncounter->"fateful encounter flag"
        !evs.contentEquals(built.expectedEvs)->"EVs"
        (0 until 6).any{(verifiedRaw[0x24+it].toInt() and 0xFF)!=0}->"contest stats"
        (0x2C until 0x40).any{(verifiedRaw[it].toInt() and 0xFF)!=0}->
            "ribbon and training metadata"
        (verifiedRaw[0x2B].toInt() and 0xFF)!=
            ((source.pokerusStrain shl 4) or source.pokerusDays)->"Pokérus"
        !exactPk6StringField(verifiedRaw,0x40,26,built.expectedNickname)->"nickname"
        ((ivWord ushr 31) and 1L)!=(if(built.customNickname)1L else 0L)->"nickname flag"
        !moves.contentEquals(built.expectedMoves)->"moves"
        !movePp.contentEquals(built.expectedMovePp)->"move PP"
        !nativePpUps.contentEquals(ppUps)->"PP-Up data"
        (0 until 4).any{readPk6U16(verifiedRaw,0x6A+it*2)!=0}->"relearn moves"
        readPk6U16(verifiedRaw,0x72)!=0->"Secret Super Training flags"
        !ivs.contentEquals(built.expectedIvs)->"IVs"
        ((ivWord ushr 30) and 1L)!=0L->"Egg flag"
        !exactPk6StringField(verifiedRaw,0x78,26,built.trainerName)||
            handlerName!=built.trainerName->"current handler name"
        (verifiedRaw[0x92].toInt() and 0xFF)!=built.handlerGender->"current handler gender"
        (verifiedRaw[0x93].toInt() and 0xFF)!=1->"current handler"
        (0x94 until 0xA2).any{(verifiedRaw[it].toInt() and 0xFF)!=0}->
            "geographic history"
        (verifiedRaw[0xA2].toInt() and 0xFF)!=built.baseFriendship->"current handler friendship"
        (0xA3 until 0xB0).any{(verifiedRaw[it].toInt() and 0xFF)!=0}->
            "current handler affection and memory"
        !exactPk6StringField(verifiedRaw,0xB0,26,source.otName)->"Original Trainer name"
        (verifiedRaw[0xCA].toInt() and 0xFF)!=source.friendship->"Original Trainer friendship"
        (0xCB until 0xD1).any{(verifiedRaw[it].toInt() and 0xFF)!=0}->
            "Original Trainer affection and memory"
        (verifiedRaw[0xD1].toInt() and 0xFF)!=0||
            (verifiedRaw[0xD2].toInt() and 0xFF)!=0||
            (verifiedRaw[0xD3].toInt() and 0xFF)!=0->"Egg date"
        (verifiedRaw[0xD4].toInt() and 0xFF)!=built.metYear||
            (verifiedRaw[0xD5].toInt() and 0xFF)!=built.metMonth||
            (verifiedRaw[0xD6].toInt() and 0xFF)!=built.metDay->"met date"
        (verifiedRaw[0xD7].toInt() and 0xFF)!=0->"met-data padding"
        readPk6U16(verifiedRaw,0xD8)!=0->"Egg location"
        readPk6U16(verifiedRaw,0xDA)!=30001->"met location"
        (verifiedRaw[0xDC].toInt() and 0xFF)!=source.ball->"Ball"
        (verifiedRaw[0xDD].toInt() and 0x7F)!=source.metLevel->"met level"
        ((verifiedRaw[0xDD].toInt() ushr 7) and 1)!=source.otGender->"Original Trainer gender"
        (verifiedRaw[0xDE].toInt() and 0xFF)!=0->"Hyper Training flags"
        (verifiedRaw[0xDF].toInt() and 0xFF)!=source.originGame->"origin game"
        (verifiedRaw[0xE0].toInt() and 0xFF)!=0->"country"
        (verifiedRaw[0xE1].toInt() and 0xFF)!=0->"region"
        (verifiedRaw[0xE2].toInt() and 0xFF)!=0->"console region"
        (verifiedRaw[0xE3].toInt() and 0xFF)!=source.language->"language"
        (0xE4 until verifiedRaw.size).any{(verifiedRaw[it].toInt() and 0xFF)!=0}->
            "trailing reserved data"
        else->null
    }
}

internal fun verifyGen3ToGen7Pk7Bytes(
    built:BuiltGen3ToGen7Pk7,
    source:MainActivity.PokemonEntry,
    converted:MainActivity.PokemonEntry?,
    handlerName:String,
    verifiedRaw:ByteArray,
    ppUps:IntArray
):ByteArray {
    val pokemon=converted?:error("The converted PK7 could not be parsed.")
    val mismatch=gen3ToGen7Pk7Mismatch(built,source,pokemon,handlerName,verifiedRaw,ppUps)
    require(mismatch==null){"The converted PK7 differs in $mismatch."}
    return built.encrypted
}

internal fun gen2ToGen6BuiltPkMismatchBytes(
    encrypted:ByteArray,
    pokemon:MainActivity.PokemonEntry,
    source:MainActivity.Gen2Pokemon,
    expectedName:String,
    customNickname:Boolean,
    abilityId:Int,
    abilityNumber:Int,
    pid:Long,
    nature:Int,
    gender:Int,
    evs:IntArray,
    expectedPpUps:IntArray,
    ivs:IntArray,
    language:Int,
    originGame:Int,
    actualPpUps:IntArray,
    actualHandlerName:String,
    expectedHandlerName:String,
    expectedHandlerGender:Int
):String? {
    val native=decryptPk6Bytes(encrypted,encrypted.size)
    val nativePid=readPk6U32(native,0x18)
    val shiny=(source.tid xor (nativePid.toInt() and 0xFFFF) xor ((nativePid.toInt() ushr 16) and 0xFFFF))<16
    val genderForm=native[0x1D].toInt() and 0xFF
    val ivWord=readPk6U32(native,0x74)
    val nativeMoves=IntArray(4){readPk6U16(native,0x5A+it*2)}
    val nativeMovePp=IntArray(4){native[0x62+it].toInt() and 0xFF}
    val nativePpUps=IntArray(4){native[0x66+it].toInt() and 0xFF}
    val nativeEvs=IntArray(6){native[0x1E+it].toInt() and 0xFF}
    val nativeIvs=IntArray(6){((ivWord ushr (it*5)) and 31L).toInt()}
    var expectedEc=((source.tid.toLong() shl 16) xor source.experience xor
        (source.species.toLong() shl 8) xor source.caughtData.toLong() xor 0x47503236L) and 0xFFFFFFFFL
    if(expectedEc==0L)expectedEc=1L
    var checksum=0
    var checksumOffset=0x08
    while(checksumOffset+1<native.size) {
        checksum=(checksum+readPk6U16(native,checksumOffset)) and 0xFFFF
        checksumOffset+=2
    }
    return when {
        !pokemon.checksumValid||readPk6U16(native,0x06)!=checksum->"checksum"
        readPk6U32(native,0x00)!=expectedEc->"Encryption Constant"
        readPk6U16(native,0x04)!=0->"sanity field"
        readPk6U16(native,0x08)!=source.species->"species"
        !exactPk6StringField(native,0x40,26,expectedName)->"nickname"
        ((ivWord ushr 31) and 1L)!=(if(customNickname)1L else 0L)->"nickname flag"
        readPk6U16(native,0x0A)!=0->"held item"
        readPk6U16(native,0x0C)!=source.tid->"Trainer ID"
        readPk6U16(native,0x0E)!=0->"Secret ID"
        readPk6U32(native,0x10)!=source.experience->"experience"
        (native[0x14].toInt() and 0xFF)!=abilityId->"ability"
        (native[0x15].toInt() and 0xFF)!=abilityNumber->"ability slot"
        nativePid!=pid->"PID"
        (native[0x1C].toInt() and 0xFF)!=nature->"nature"
        ((genderForm ushr 1) and 3)!=gender->"gender"
        (genderForm ushr 3)!=0->"form"
        !nativeEvs.contentEquals(evs)->"EVs"
        !nativeMoves.contentEquals(source.moves)->"moves"
        !nativeMovePp.contentEquals(source.movePP)->"move PP"
        !nativePpUps.contentEquals(expectedPpUps)||!actualPpUps.contentEquals(expectedPpUps)->"PP-Up data"
        !nativeIvs.contentEquals(ivs)->"IVs"
        ((ivWord ushr 30) and 1L)!=0L->"Egg flag"
        !exactPk6StringField(native,0xB0,26,source.otName)->"Original Trainer name"
        (native[0xA2].toInt() and 0xFF)!=source.happiness||
            (native[0xCA].toInt() and 0xFF)!=source.happiness->"friendship"
        (native[0x93].toInt() and 0xFF)!=1->"current handler"
        !exactPk6StringField(native,0x78,26,expectedHandlerName)||
            actualHandlerName!=expectedHandlerName->"current handler name"
        (native[0x92].toInt() and 0xFF)!=expectedHandlerGender->"current handler gender"
        (native[0x2B].toInt() and 0xFF)!=(source.pokerus and 0xFF)->"Pokérus"
        shiny!=source.shiny->"shiny state"
        (native[0xE3].toInt() and 0xFF)!=language->"language"
        (native[0x2A].toInt() and 0xFF)!=0||readPk6U16(native,0x16)!=0->"markings"
        (genderForm and 1)!=0->"fateful encounter flag"
        (0 until 4).any{readPk6U16(native,0x6A+it*2)!=0}->"relearn moves"
        readPk6U16(native,0xD8)!=0->"Egg location"
        readPk6U16(native,0xDA)!=30017->"met location"
        (native[0xDC].toInt() and 0xFF)!=4->"Poké Ball"
        (native[0xDD].toInt() and 0x7F)!=source.level->"met level"
        ((native[0xDD].toInt() ushr 7) and 1)!=0->"Original Trainer gender"
        (native[0xDF].toInt() and 0xFF)!=originGame->"origin game"
        (native[0xE0].toInt() and 0xFF)!=0->"country"
        (native[0xE1].toInt() and 0xFF)!=0->"region"
        (native[0xE2].toInt() and 0xFF)!=0->"console region"
        (native[0xD1].toInt() and 0xFF)!=0||
            (native[0xD2].toInt() and 0xFF)!=0||
            (native[0xD3].toInt() and 0xFF)!=0->"Egg date"
        (native[0xD4].toInt() and 0xFF)!=0||
            (native[0xD5].toInt() and 0xFF)!=0||
            (native[0xD6].toInt() and 0xFF)!=0->"met date"
        (native[0xDE].toInt() and 0xFF)!=0->"Hyper Training flags"
        else->null
    }
}

internal fun gen2ToGen6HandlerGenderByte(trainerGender:String):Int {
    require(trainerGender.equals("Male",true)||trainerGender.equals("Female",true)){
        "PSE could not represent the loaded Generation 6 trainer gender exactly."
    }
    return if(trainerGender.equals("Female",true))1 else 0
}

internal fun gen2ToGen7BuiltPkMismatchBytes(
    encrypted:ByteArray,
    pokemon:MainActivity.PokemonEntry,
    source:MainActivity.Gen2Pokemon,
    expectedName:String,
    customNickname:Boolean,
    abilityId:Int,
    abilityNumber:Int,
    pid:Long,
    nature:Int,
    gender:Int,
    evs:IntArray,
    expectedPpUps:IntArray,
    ivs:IntArray,
    language:Int,
    fateful:Boolean,
    originGame:Int,
    actualPpUps:IntArray,
    actualHandlerName:String,
    expectedHandlerName:String,
    expectedHandlerGender:Int
):String? {
    val native=decryptPk6Bytes(encrypted,encrypted.size)
    val nativePid=readPk6U32(native,0x18)
    val shiny=(source.tid xor (nativePid.toInt() and 0xFFFF) xor ((nativePid.toInt() ushr 16) and 0xFFFF))<16
    val genderForm=native[0x1D].toInt() and 0xFF
    val ivWord=readPk6U32(native,0x74)
    val nativeMoves=IntArray(4){readPk6U16(native,0x5A+it*2)}
    val nativeMovePp=IntArray(4){native[0x62+it].toInt() and 0xFF}
    val nativePpUps=IntArray(4){native[0x66+it].toInt() and 0xFF}
    val nativeEvs=IntArray(6){native[0x1E+it].toInt() and 0xFF}
    val nativeIvs=IntArray(6){((ivWord ushr (it*5)) and 31L).toInt()}
    var expectedEc=((source.tid.toLong() shl 16) xor source.experience xor
        (source.species.toLong() shl 8) xor source.caughtData.toLong() xor 0x47503237L) and 0xFFFFFFFFL
    if(expectedEc==0L)expectedEc=1L
    var checksum=0
    var checksumOffset=0x08
    while(checksumOffset+1<native.size) {
        checksum=(checksum+readPk6U16(native,checksumOffset)) and 0xFFFF
        checksumOffset+=2
    }
    return when {
        !pokemon.checksumValid||readPk6U16(native,0x06)!=checksum->"checksum"
        readPk6U32(native,0x00)!=expectedEc->"Encryption Constant"
        readPk6U16(native,0x04)!=0->"sanity field"
        readPk6U16(native,0x08)!=source.species->"species"
        !exactPk6StringField(native,0x40,26,expectedName)->"nickname"
        ((ivWord ushr 31) and 1L)!=(if(customNickname)1L else 0L)->"nickname flag"
        readPk6U16(native,0x0A)!=0->"held item"
        readPk6U16(native,0x0C)!=source.tid->"Trainer ID"
        readPk6U16(native,0x0E)!=0->"Secret ID"
        readPk6U32(native,0x10)!=source.experience->"experience"
        (native[0x14].toInt() and 0xFF)!=abilityId->"ability"
        (native[0x15].toInt() and 0xFF)!=abilityNumber->"ability slot"
        nativePid!=pid->"PID"
        (native[0x1C].toInt() and 0xFF)!=nature->"nature"
        ((genderForm ushr 1) and 3)!=gender->"gender"
        (genderForm ushr 3)!=0->"form"
        !nativeEvs.contentEquals(evs)->"EVs"
        !nativeMoves.contentEquals(source.moves)->"moves"
        !nativeMovePp.contentEquals(source.movePP)->"move PP"
        !nativePpUps.contentEquals(expectedPpUps)||!actualPpUps.contentEquals(expectedPpUps)->"PP-Up data"
        !nativeIvs.contentEquals(ivs)->"IVs"
        ((ivWord ushr 30) and 1L)!=0L->"Egg flag"
        !exactPk6StringField(native,0xB0,26,source.otName)->"Original Trainer name"
        (native[0xA2].toInt() and 0xFF)!=source.happiness||
            (native[0xCA].toInt() and 0xFF)!=source.happiness->"friendship"
        (native[0x93].toInt() and 0xFF)!=1->"current handler"
        !exactPk6StringField(native,0x78,26,expectedHandlerName)||
            actualHandlerName!=expectedHandlerName->"current handler name"
        (native[0x92].toInt() and 0xFF)!=expectedHandlerGender->"current handler gender"
        (native[0x2B].toInt() and 0xFF)!=(source.pokerus and 0xFF)->"Pokérus"
        shiny!=source.shiny->"shiny state"
        (native[0xE3].toInt() and 0xFF)!=language->"language"
        readPk6U16(native,0x16)!=0->"markings"
        ((genderForm and 1)!=0)!=fateful->"fateful encounter flag"
        (0 until 4).any{readPk6U16(native,0x6A+it*2)!=0}->"relearn moves"
        readPk6U16(native,0xD8)!=0->"Egg location"
        readPk6U16(native,0xDA)!=30017->"met location"
        (native[0xDC].toInt() and 0xFF)!=4->"Poké Ball"
        (native[0xDD].toInt() and 0x7F)!=source.level->"met level"
        ((native[0xDD].toInt() ushr 7) and 1)!=0->"Original Trainer gender"
        (native[0xDF].toInt() and 0xFF)!=originGame->"origin game"
        (native[0xE0].toInt() and 0xFF)!=0->"country"
        (native[0xE1].toInt() and 0xFF)!=0->"region"
        (native[0xE2].toInt() and 0xFF)!=0->"console region"
        (native[0xD1].toInt() and 0xFF)!=0||
            (native[0xD2].toInt() and 0xFF)!=0||
            (native[0xD3].toInt() and 0xFF)!=0->"Egg date"
        (native[0xD4].toInt() and 0xFF)!=0||
            (native[0xD5].toInt() and 0xFF)!=0||
            (native[0xD6].toInt() and 0xFF)!=0->"met date"
        (native[0xDE].toInt() and 0xFF)!=0->"Hyper Training flags"
        else->null
    }
}

internal fun gen2ForwardBuiltPkMismatchBytes(
    pokemon:MainActivity.PokemonEntry,
    source:MainActivity.Gen2Pokemon,
    expectedName:String,
    customNickname:Boolean,
    abilityId:Int,
    abilityNumber:Int,
    pid:Long,
    nature:Int,
    gender:Int,
    evs:IntArray,
    expectedPpUps:IntArray,
    ivs:IntArray,
    language:Int,
    fateful:Boolean,
    originGame:Int,
    actualPpUps:IntArray,
    actualHandlerName:String,
    expectedHandlerName:String
):String?=when {
    !pokemon.checksumValid->"checksum"
    pokemon.species!=source.species->"species"
    pokemon.nickname!=expectedName->"nickname"
    pokemon.isNicknamed!=customNickname->"nickname flag"
    pokemon.heldItem!=0->"held item"
    pokemon.tid!=source.tid->"Trainer ID"
    pokemon.sid!=0->"Secret ID"
    pokemon.experience!=source.experience->"experience"
    pokemon.ability!=abilityId->"ability"
    pokemon.abilityNumber!=abilityNumber->"ability slot"
    pokemon.pid!=pid->"PID"
    pokemon.nature!=nature->"nature"
    pokemon.gender!=gender->"gender"
    pokemon.form!=0->"form"
    !pokemon.evs.contentEquals(evs)->"EVs"
    !pokemon.moves.contentEquals(source.moves)->"moves"
    !pokemon.movePP.contentEquals(source.movePP)->"move PP"
    !actualPpUps.contentEquals(expectedPpUps)->"PP-Up data"
    !pokemon.ivs.contentEquals(ivs)->"IVs"
    pokemon.isEgg->"Egg flag"
    pokemon.otName!=source.otName->"Original Trainer name"
    pokemon.friendship!=source.happiness->"friendship"
    pokemon.currentHandler!=1->"current handler"
    actualHandlerName!=expectedHandlerName->"current handler name"
    pokemon.pokerusDays!=(source.pokerus and 0xF)||pokemon.pokerusStrain!=((source.pokerus ushr 4) and 0xF)->"Pokérus"
    pokemon.shiny!=source.shiny->"shiny state"
    pokemon.language!=language->"language"
    pokemon.markingValue!=0->"markings"
    pokemon.fatefulEncounter!=fateful->"fateful encounter flag"
    pokemon.relearnMoves.any { it!=0 }->"relearn moves"
    pokemon.eggLocation!=0->"Egg location"
    pokemon.metLocation!=30017->"met location"
    pokemon.ball!=4->"Poké Ball"
    pokemon.metLevel!=source.level.coerceIn(1,100)->"met level"
    pokemon.otGender!=0->"Original Trainer gender"
    pokemon.originGame!=originGame->"origin game"
    pokemon.country!=0->"country"
    pokemon.region!=0->"region"
    pokemon.consoleRegion!=0->"console region"
    pokemon.eggYear!=0||pokemon.eggMonth!=0||pokemon.eggDay!=0->"Egg date"
    pokemon.metYear!=0||pokemon.metMonth!=0||pokemon.metDay!=0->"met date"
    pokemon.hyperTrainFlags!=0->"Hyper Training flags"
    else->null
}

internal data class BuiltGen2ToGen7Pk7(
    val encrypted:ByteArray,
    val pid:Long,
    val language:Int,
    val fateful:Boolean,
    val handlerGender:Int
)

internal fun buildGen2ToGen7Pk7Bytes(
    source:MainActivity.Gen2Pokemon,
    trainerName:String,
    trainerGender:String,
    transferMeta:MainActivity.Gen1ToGen7TransferMeta,
    nature:Int,
    gender:Int,
    originGame:Int,
    ppUps:IntArray,
    evs:IntArray,
    ivs:IntArray,
    expectedName:String,
    customNickname:Boolean,
    storedSize:Int,
    destinationLanguage:Int,
    forceShinyState:(Long,Int,Boolean)->Long,
    writeString:(ByteArray,Int,Int,String)->Unit,
    updateChecksum:(ByteArray)->Unit,
    encrypt:(ByteArray)->ByteArray
):BuiltGen2ToGen7Pk7 {
    require(source.level in 1..100){"The Gen 2 source level is outside the native 1–100 range."}
    require(trainerGender.equals("Male",true)||trainerGender.equals("Female",true)){
        "PSE could not represent the loaded Generation 7 trainer gender exactly."
    }
    val pk=ByteArray(storedSize)
    var ec=((source.tid.toLong() shl 16) xor source.experience xor (source.species.toLong() shl 8) xor source.caughtData.toLong() xor 0x47503237L) and 0xFFFFFFFFL
    if(ec==0L)ec=1L
    writeGen1ToGen4U32(pk,0x00,ec)
    writeGen1ToGen4U16(pk,0x04,0)
    writeGen1ToGen4U16(pk,0x08,source.species)
    writeGen1ToGen4U16(pk,0x0A,0)
    writeGen1ToGen4U16(pk,0x0C,source.tid)
    writeGen1ToGen4U16(pk,0x0E,0)
    writeGen1ToGen4U32(pk,0x10,source.experience)
    pk[0x14]=transferMeta.abilityId.toByte()
    pk[0x15]=transferMeta.abilityNumber.toByte()
    writeGen1ToGen4U16(pk,0x16,0)
    val pid=forceShinyState((ec xor 0xA5A55A5AL) and 0xFFFFFFFFL,source.tid,source.shiny)
    writeGen1ToGen4U32(pk,0x18,pid)
    pk[0x1C]=nature.toByte()
    val fateful=source.species==251
    pk[0x1D]=(((gender and 3) shl 1) or (if(fateful)1 else 0)).toByte()
    for(i in 0..5)pk[0x1E+i]=evs[i].toByte()
    pk[0x2B]=source.pokerus.toByte()
    writeString(pk,0x40,26,expectedName)
    for(i in 0..3) {
        val move=source.moves[i]
        writeGen1ToGen4U16(pk,0x5A+i*2,move)
        pk[0x62+i]=if(move==0)0 else source.movePP[i].toByte()
        pk[0x66+i]=if(move==0)0 else ppUps[i].toByte()
    }
    var ivWord=0L
    for(i in 0..5)ivWord=ivWord or ((ivs[i].toLong() and 31L) shl(i*5))
    if(customNickname)ivWord=ivWord or 0x80000000L
    writeGen1ToGen4U32(pk,0x74,ivWord)
    writeString(pk,0x78,26,trainerName)
    val handlerGender=if(trainerGender.equals("Female",true))1 else 0
    pk[0x92]=handlerGender.toByte()
    pk[0x93]=1
    pk[0xA2]=source.happiness.toByte()
    writeString(pk,0xB0,26,source.otName)
    pk[0xCA]=source.happiness.toByte()
    writeGen1ToGen4U16(pk,0xD8,0)
    writeGen1ToGen4U16(pk,0xDA,30017)
    pk[0xDC]=4
    pk[0xDD]=source.level.toByte()
    pk[0xDF]=originGame.toByte()
    require(destinationLanguage in setOf(1,2,3,4,5,7,8,9,10)){
        "The Generation 7 destination language could not be represented safely."
    }
    val language=destinationLanguage
    pk[0xE3]=language.toByte()
    updateChecksum(pk)
    return BuiltGen2ToGen7Pk7(encrypt(pk),pid,language,fateful,handlerGender)
}

internal data class BuiltGen1ToGen7Pk7(
    val encrypted:ByteArray,
    val encryptionConstant:Long,
    val dex:Int,
    val nature:Int,
    val transferExperience:Long,
    val pid:Long,
    val shiny:Boolean,
    val gender:Int,
    val fateful:Boolean,
    val nickname:String,
    val customNickname:Boolean,
    val healedPp:IntArray,
    val ivs:IntArray,
    val language:Int,
    val metYear:Int,
    val metMonth:Int,
    val metDay:Int,
    val trainerName:String,
    val trainerGender:Int,
    val baseFriendship:Int,
    val abilityId:Int,
    val abilityNumber:Int
)

internal fun buildGen1ToGen7Pk7Bytes(
    sourceBankBytes:ByteArray,
    source:MainActivity.Gen1Pokemon,
    destinationSize:Int,
    trainerName:String,
    trainerGender:String,
    speciesMeta:MainActivity.Gen1SpeciesMeta,
    transferMeta:MainActivity.Gen1ToGen7TransferMeta,
    dex:Int,
    defaultName:String,
    expectedBankSize:Int,
    smSize:Int,
    usumSize:Int,
    storedSize:Int,
    destinationLanguage:Int,
    randomU32:(java.security.SecureRandom)->Long,
    shuffledIvs:(Int,java.security.SecureRandom)->IntArray,
    forceShinyState:(Long,Int,Boolean)->Long,
    experienceForLevel:(String,Int)->Long,
    shinyFromDvs:(IntArray)->Boolean,
    transferGender:(MainActivity.Gen1Pokemon,Int)->Int,
    writeString:(ByteArray,Int,Int,String)->Unit,
    updateChecksum:(ByteArray)->Unit,
    encrypt:(ByteArray)->ByteArray
):BuiltGen1ToGen7Pk7 {
    require(destinationSize==smSize||destinationSize==usumSize){"A Generation 7 destination save is required."}
    require(sourceBankBytes.size==expectedBankSize){"The preserved Gen 1 Bank record has an unexpected size."}
    require(source.moves.all { it in 0..165 }){"A Gen 1 move could not be represented in Generation 7."}
    require(source.level in 1..100){"The Gen 1 source level is outside the native 1–100 range."}
    require(trainerGender.equals("Male",true)||trainerGender.equals("Female",true)){
        "PSE could not represent the loaded Generation 7 trainer gender exactly."
    }
    require(source.movePpUps.all { it in 0..3 }){"The Gen 1 PP-Up values could not be represented safely."}
    require((0..3).all { i->source.moves[i]!=0||(source.movePP[i]==0&&source.movePpUps[i]==0) }){"An empty Gen 1 move slot contains PP or PP-Up data that cannot be preserved."}
    val rng=java.security.SecureRandom()
    val pk=ByteArray(storedSize)
    val ec=randomU32(rng)
    writeGen1ToGen4U32(pk,0x00,ec)
    writeGen1ToGen4U16(pk,0x04,0)
    writeGen1ToGen4U16(pk,0x08,dex)
    writeGen1ToGen4U16(pk,0x0A,0)
    writeGen1ToGen4U16(pk,0x0C,source.tid)
    writeGen1ToGen4U16(pk,0x0E,0)
    val nature=(source.experience%25L).toInt().coerceIn(0,24)
    val transferExperience=experienceForLevel(speciesMeta.growth,source.level)
    writeGen1ToGen4U32(pk,0x10,transferExperience)
    pk[0x14]=transferMeta.abilityId.toByte()
    pk[0x15]=transferMeta.abilityNumber.toByte()
    writeGen1ToGen4U16(pk,0x16,0)
    val shiny=shinyFromDvs(source.dvs)
    val pid=forceShinyState(randomU32(rng),source.tid,shiny)
    writeGen1ToGen4U32(pk,0x18,pid)
    pk[0x1C]=nature.toByte()
    val gender=transferGender(source,transferMeta.genderRate)
    val fateful=dex==151
    pk[0x1D]=(((gender and 3) shl 1) or (if(fateful)1 else 0)).toByte()
    for(i in 0 until 6)pk[0x1E+i]=0
    pk[0x2B]=0
    val custom=source.nickname.isNotBlank()&&!source.nickname.equals(defaultName,true)
    val nickname=if(custom)source.nickname else defaultName
    writeString(pk,0x40,26,nickname)
    val healedPp=IntArray(4)
    for(i in 0..3) {
        val move=source.moves[i]
        writeGen1ToGen4U16(pk,0x5A+i*2,move)
        if(move==0) {
            healedPp[i]=0
            pk[0x62+i]=0
            pk[0x66+i]=0
        } else {
            val base=transferMeta.moveBasePp[move]?:error("Move #$move has no documented Generation 7 base-PP mapping.")
            require(base in 1..63){"Move #$move has an invalid Generation 7 base-PP mapping."}
            val ppUps=source.movePpUps[i]
            healedPp[i]=(base*(5+ppUps)/5).coerceIn(1,64)
            pk[0x62+i]=healedPp[i].toByte()
            pk[0x66+i]=ppUps.toByte()
        }
    }
    val ivs=shuffledIvs(if(dex==151)5 else 3,rng)
    var ivWord=0L
    for(i in 0..5)ivWord=ivWord or ((ivs[i].toLong() and 31L) shl(i*5))
    if(custom)ivWord=ivWord or 0x80000000L
    writeGen1ToGen4U32(pk,0x74,ivWord)
    writeString(pk,0x78,26,trainerName)
    val handlerGender=if(trainerGender.equals("Female",true))1 else 0
    pk[0x92]=handlerGender.toByte()
    pk[0x93]=1
    pk[0xA2]=transferMeta.baseFriendship.toByte()
    writeString(pk,0xB0,26,source.otName)
    pk[0xCA]=transferMeta.baseFriendship.toByte()
    val calendar=java.util.Calendar.getInstance()
    val metYear=(calendar.get(java.util.Calendar.YEAR)-2000).coerceIn(0,255)
    val metMonth=calendar.get(java.util.Calendar.MONTH)+1
    val metDay=calendar.get(java.util.Calendar.DAY_OF_MONTH)
    pk[0xD4]=metYear.toByte()
    pk[0xD5]=metMonth.toByte()
    pk[0xD6]=metDay.toByte()
    writeGen1ToGen4U16(pk,0xD8,0)
    writeGen1ToGen4U16(pk,0xDA,30013)
    pk[0xDC]=4
    pk[0xDD]=source.level.toByte()
    pk[0xDE]=0
    pk[0xDF]=35
    pk[0xE0]=0
    pk[0xE1]=0
    pk[0xE2]=0
    require(destinationLanguage in setOf(1,2,3,4,5,7,8,9,10)){
        "The Generation 7 destination language could not be represented safely."
    }
    val language=destinationLanguage
    pk[0xE3]=language.toByte()
    updateChecksum(pk)
    return BuiltGen1ToGen7Pk7(encrypt(pk),ec,dex,nature,transferExperience,pid,shiny,gender,fateful,nickname,custom,healedPp,ivs,language,metYear,metMonth,metDay,trainerName,handlerGender,transferMeta.baseFriendship,transferMeta.abilityId,transferMeta.abilityNumber)
}

internal fun verifyGen1ToGen7Pk7Bytes(
    built:BuiltGen1ToGen7Pk7,
    source:MainActivity.Gen1Pokemon,
    converted:MainActivity.PokemonEntry?,
    ppUps:IntArray,
    handlerName:String
):ByteArray {
    val pokemon=converted?:throw IllegalArgumentException("The converted PK7 could not be parsed.")
    val native=decryptPk6Bytes(built.encrypted,built.encrypted.size)
    val pid=readPk6U32(native,0x18)
    val shiny=(source.tid xor (pid.toInt() and 0xFFFF) xor ((pid.toInt() ushr 16) and 0xFFFF))<16
    val genderForm=native[0x1D].toInt() and 0xFF
    val ivWord=readPk6U32(native,0x74)
    val moves=IntArray(4){readPk6U16(native,0x5A+it*2)}
    val movePp=IntArray(4){native[0x62+it].toInt() and 0xFF}
    val nativePpUps=IntArray(4){native[0x66+it].toInt() and 0xFF}
    val evs=IntArray(6){native[0x1E+it].toInt() and 0xFF}
    val ivs=IntArray(6){((ivWord ushr (it*5)) and 31L).toInt()}
    var checksum=0
    var checksumOffset=0x08
    while(checksumOffset+1<native.size) {
        checksum=(checksum+readPk6U16(native,checksumOffset)) and 0xFFFF
        checksumOffset+=2
    }
    val mismatch=when {
        !pokemon.checksumValid||readPk6U16(native,0x06)!=checksum->"PK7 checksum"
        readPk6U32(native,0x00)!=built.encryptionConstant->"Encryption Constant"
        readPk6U16(native,0x04)!=0->"sanity field"
        readPk6U16(native,0x08)!=built.dex->"species"
        !exactPk6StringField(native,0x40,26,built.nickname)->"nickname"
        ((ivWord ushr 31) and 1L)!=(if(built.customNickname)1L else 0L)->"nickname flag"
        readPk6U16(native,0x0A)!=0->"held item"
        readPk6U16(native,0x0C)!=source.tid->"Trainer ID"
        readPk6U16(native,0x0E)!=0->"Secret ID"
        readPk6U32(native,0x10)!=built.transferExperience->"experience"
        (native[0x14].toInt() and 0xFF)!=built.abilityId->"ability"
        (native[0x15].toInt() and 0xFF)!=built.abilityNumber->"ability slot"
        pid!=built.pid->"PID"
        (native[0x1C].toInt() and 0xFF)!=built.nature->"nature"
        ((genderForm ushr 1) and 3)!=built.gender->"gender"
        (genderForm ushr 3)!=0->"form"
        !evs.contentEquals(IntArray(6))->"EVs"
        !moves.contentEquals(source.moves)->"moves"
        !movePp.contentEquals(built.healedPp)->"move PP"
        !nativePpUps.contentEquals(source.movePpUps)||!ppUps.contentEquals(source.movePpUps)->"move PP Ups"
        !ivs.contentEquals(built.ivs)->"IVs"
        ((ivWord ushr 30) and 1L)!=0L->"Egg flag"
        !exactPk6StringField(native,0xB0,26,source.otName)->"Original Trainer name"
        (native[0xA2].toInt() and 0xFF)!=built.baseFriendship||
            (native[0xCA].toInt() and 0xFF)!=built.baseFriendship->"friendship"
        (0xCB until 0xD1).any{(native[it].toInt() and 0xFF)!=0}->"Original Trainer affection and memory"
        (native[0x93].toInt() and 0xFF)!=1->"current handler"
        !exactPk6StringField(native,0x78,26,built.trainerName)||handlerName!=built.trainerName->"current handler name"
        (native[0x92].toInt() and 0xFF)!=built.trainerGender->"current handler gender"
        (0x94 until 0xA2).any{(native[it].toInt() and 0xFF)!=0}->"geographic history"
        (0xA3 until 0xB0).any{(native[it].toInt() and 0xFF)!=0}->"current handler affection and memory"
        (native[0x2B].toInt() and 0xFF)!=0->"Pokérus"
        shiny!=built.shiny->"shiny state"
        (native[0xE3].toInt() and 0xFF)!=built.language->"language"
        (native[0x2A].toInt() and 0xFF)!=0->"markings byte"
        readPk6U16(native,0x16)!=0->"markings"
        (0 until 6).any{(native[0x24+it].toInt() and 0xFF)!=0}->"contest stats"
        (0x2C until 0x40).any{(native[it].toInt() and 0xFF)!=0}->"ribbon and training metadata"
        ((genderForm and 1)!=0)!=built.fateful->"fateful encounter flag"
        (0 until 4).any{readPk6U16(native,0x6A+it*2)!=0}->"relearn moves"
        readPk6U16(native,0x72)!=0->"Secret Super Training flags"
        readPk6U16(native,0xD8)!=0->"Egg location"
        readPk6U16(native,0xDA)!=30013->"met location"
        (native[0xDC].toInt() and 0xFF)!=4->"Poké Ball"
        (native[0xDD].toInt() and 0x7F)!=source.level->"met level"
        ((native[0xDD].toInt() ushr 7) and 1)!=0->"Original Trainer gender"
        (native[0xDF].toInt() and 0xFF)!=35->"origin game"
        (native[0xE0].toInt() and 0xFF)!=0->"country"
        (native[0xE1].toInt() and 0xFF)!=0->"region"
        (native[0xE2].toInt() and 0xFF)!=0->"console region"
        (native[0xD1].toInt() and 0xFF)!=0||
            (native[0xD2].toInt() and 0xFF)!=0||
            (native[0xD3].toInt() and 0xFF)!=0->"Egg date"
        (native[0xD4].toInt() and 0xFF)!=built.metYear||
            (native[0xD5].toInt() and 0xFF)!=built.metMonth||
            (native[0xD6].toInt() and 0xFF)!=built.metDay->"met date"
        (native[0xD7].toInt() and 0xFF)!=0->"met data padding"
        (native[0xDE].toInt() and 0xFF)!=0->"Hyper Training flags"
        (0xE4 until native.size).any{(native[it].toInt() and 0xFF)!=0}->"trailing reserved data"
        else->null
    }
    require(mismatch==null){"The converted PK7 differs in $mismatch."}
    return built.encrypted
}

internal data class BuiltGen1ToGen6Pk6(
    val encrypted:ByteArray,
    val dex:Int,
    val shiny:Boolean,
    val nature:Int,
    val pid:Long,
    val gender:Int,
    val evs:IntArray,
    val ivs:IntArray,
    val nickname:String,
    val customNickname:Boolean,
    val language:Int,
    val metYear:Int,
    val metMonth:Int,
    val metDay:Int,
    val trainerName:String,
    val trainerGender:Int
)

internal fun buildGen1ToGen6Pk6Bytes(
    bankBytes:ByteArray,
    source:MainActivity.Gen1Pokemon,
    expectedBankSize:Int,
    destinationSize:Int,
    xySize:Int,
    orasSize:Int,
    trainerGameId:Int,
    trainerName:String,
    trainerGender:String,
    baseFriendship:Int,
    abilityId:Int,
    abilityNumber:Int,
    genderRate:Int,
    dex:Int,
    storedSize:Int,
    defaultName:String,
    destinationLanguage:Int,
    shinyFromDvs:(IntArray)->Boolean,
    forceShinyState:(Long,Int,Boolean)->Long,
    writeString:(ByteArray,Int,Int,String)->Unit,
    updateChecksum:(ByteArray)->Unit,
    encrypt:(ByteArray)->ByteArray
):BuiltGen1ToGen6Pk6 {
    require(bankBytes.size==expectedBankSize){"The preserved Gen 1 Bank record has an unexpected size."}
    require(destinationSize==xySize||destinationSize==orasSize){"A valid Generation 6 destination save is required."}
    require(trainerGameId in 24..27){"PSE could not identify the loaded Generation 6 title."}
    require(trainerGender.equals("Male",true)||trainerGender.equals("Female",true)){
        "PSE could not represent the loaded Generation 6 trainer gender exactly."
    }
    require(abilityNumber in 1..2){"The canonical normal ability slot is not representable in Generation 6."}
    require(source.moves.all { it in 0..165 }){"A Gen 1 move could not be represented in Generation 6."}
    require(source.level in 1..100){"The Gen 1 source level is outside the native 1–100 range."}
    require(source.movePP.all { it in 0..63 }){"A Gen 1 current-PP value is outside the native stored range."}
    require(source.movePpUps.all { it in 0..3 }){"The Gen 1 PP-Up values could not be represented safely."}
    require((0..3).all { i->source.moves[i]!=0||(source.movePP[i]==0&&source.movePpUps[i]==0) }){"An empty Gen 1 move slot contains PP or PP-Up data that cannot be preserved."}
    val out=ByteArray(storedSize)
    var ec=((source.tid.toLong() shl 16) xor source.experience xor dex.toLong() xor 0x47503136L) and 0xFFFFFFFFL
    if(ec==0L)ec=1L
    writeGen1ToGen4U32(out,0,ec)
    writeGen1ToGen4U16(out,0x08,dex)
    writeGen1ToGen4U16(out,0x0C,source.tid)
    writeGen1ToGen4U16(out,0x0E,0)
    writeGen1ToGen4U32(out,0x10,source.experience)
    out[0x14]=abilityId.toByte()
    out[0x15]=abilityNumber.toByte()
    val shiny=shinyFromDvs(source.dvs)
    val pid=forceShinyState((ec xor 0xA5A55A5AL) and 0xFFFFFFFFL,source.tid,shiny)
    writeGen1ToGen4U32(out,0x18,pid)
    val nature=(source.experience%25L).toInt()
    out[0x1C]=nature.toByte()
    val gender=gen1ToGen5GenderForRate(source,genderRate)
    out[0x1D]=((gender and 3) shl 1).toByte()
    val evs=intArrayOf(
        (source.statExp[0]/257).coerceIn(0,252),
        (source.statExp[1]/257).coerceIn(0,252),
        (source.statExp[2]/257).coerceIn(0,252),
        (source.statExp[3]/257).coerceIn(0,252),
        (source.statExp[4]/257).coerceIn(0,252),
        (source.statExp[4]/257).coerceIn(0,252)
    )
    var total=evs.sum()
    while(total>510) {
        val index=evs.indices.maxByOrNull { evs[it] }?:0
        if(evs[index]==0)break
        evs[index]--
        total--
    }
    for(i in 0..5)out[0x1E+i]=evs[i].toByte()
    val custom=source.nickname.isNotBlank()&&!source.nickname.equals(defaultName,true)
    val nickname=if(custom)source.nickname else defaultName
    writeString(out,0x40,26,nickname)
    for(i in 0..3) {
        writeGen1ToGen4U16(out,0x5A+i*2,source.moves[i])
        out[0x62+i]=(if(source.moves[i]==0)0 else source.movePP[i]).toByte()
        out[0x66+i]=source.movePpUps[i].toByte()
    }
    val ivs=intArrayOf(source.dvs[0],source.dvs[1],source.dvs[2],source.dvs[3],source.dvs[4],source.dvs[4]).map { (it*2).coerceIn(0,31) }.toIntArray()
    var ivWord=0L
    for(i in 0..5)ivWord=ivWord or ((ivs[i].toLong() and 31L) shl(i*5))
    if(custom)ivWord=ivWord or 0x80000000L
    writeGen1ToGen4U32(out,0x74,ivWord)
    writeString(out,0x78,26,trainerName)
    val handlerGender=if(trainerGender.equals("Female",true))1 else 0
    out[0x92]=handlerGender.toByte()
    out[0x93]=1
    out[0xA2]=baseFriendship.toByte()
    writeString(out,0xB0,26,source.otName)
    out[0xCA]=baseFriendship.toByte()
    val calendar=java.util.Calendar.getInstance()
    val metYear=(calendar.get(java.util.Calendar.YEAR)-2000).coerceIn(0,255)
    val metMonth=calendar.get(java.util.Calendar.MONTH)+1
    val metDay=calendar.get(java.util.Calendar.DAY_OF_MONTH)
    out[0xD4]=metYear.toByte()
    out[0xD5]=metMonth.toByte()
    out[0xD6]=metDay.toByte()
    writeGen1ToGen4U16(out,0xD8,0)
    writeGen1ToGen4U16(out,0xDA,30013)
    out[0xDC]=4
    out[0xDD]=source.level.toByte()
    out[0xDF]=35
    require(destinationLanguage in setOf(1,2,3,4,5,7,8)){
        "The Generation 6 destination language could not be represented safely."
    }
    val language=destinationLanguage
    out[0xE3]=language.toByte()
    updateChecksum(out)
    return BuiltGen1ToGen6Pk6(encrypt(out),dex,shiny,nature,pid,gender,evs,ivs,nickname,custom,language,metYear,metMonth,metDay,trainerName,handlerGender)
}

internal fun verifyGen1ToGen6Pk6Bytes(
    built:BuiltGen1ToGen6Pk6,
    source:MainActivity.Gen1Pokemon,
    converted:MainActivity.PokemonEntry?,
    baseFriendship:Int,
    abilityId:Int,
    abilityNumber:Int,
    handlerName:String,
    ppUps:IntArray
):ByteArray {
    val pokemon=converted?:error("The converted PK6 could not be parsed.")
    val native=decryptPk6Bytes(built.encrypted,built.encrypted.size)
    val derivedEc=((source.tid.toLong() shl 16) xor source.experience xor built.dex.toLong() xor 0x47503136L) and 0xFFFFFFFFL
    val expectedEc=if(derivedEc==0L)1L else derivedEc
    val pid=readPk6U32(native,0x18)
    val shiny=(source.tid xor (pid.toInt() and 0xFFFF) xor ((pid.toInt() ushr 16) and 0xFFFF))<16
    val ivWord=readPk6U32(native,0x74)
    val moves=IntArray(4){readPk6U16(native,0x5A+it*2)}
    val movePp=IntArray(4){native[0x62+it].toInt() and 0xFF}
    val nativePpUps=IntArray(4){native[0x66+it].toInt() and 0xFF}
    val evs=IntArray(6){native[0x1E+it].toInt() and 0xFF}
    val ivs=IntArray(6){((ivWord ushr (it*5)) and 31L).toInt()}
    var checksum=0
    var checksumOffset=0x08
    while(checksumOffset+1<native.size) {
        checksum=(checksum+readPk6U16(native,checksumOffset)) and 0xFFFF
        checksumOffset+=2
    }
    val mismatch=when {
        !pokemon.checksumValid||readPk6U16(native,0x06)!=checksum->"PK6 checksum"
        readPk6U32(native,0x00)!=expectedEc->"Encryption Constant"
        readPk6U16(native,0x04)!=0->"sanity field"
        readPk6U16(native,0x08)!=built.dex->"species"
        readPk6U16(native,0x0C)!=source.tid->"Trainer ID"
        readPk6U16(native,0x0E)!=0->"Secret ID"
        !exactPk6StringField(native,0x40,26,built.nickname)->"nickname"
        ((ivWord ushr 31) and 1L)!=(if(built.customNickname)1L else 0L)->"nickname flag"
        !exactPk6StringField(native,0xB0,26,source.otName)->"Original Trainer name"
        readPk6U32(native,0x10)!=source.experience->"experience"
        (native[0x14].toInt() and 0xFF)!=abilityId->"ability"
        (native[0x15].toInt() and 0xFF)!=abilityNumber->"ability slot"
        pid!=built.pid->"PID"
        (native[0x1D].toInt() and 0xFF)!=((built.gender and 3) shl 1)->"gender, form or fateful encounter flag"
        (native[0x1C].toInt() and 0xFF)!=built.nature->"nature"
        shiny!=built.shiny->"shiny state"
        (native[0xA2].toInt() and 0xFF)!=baseFriendship||(native[0xCA].toInt() and 0xFF)!=baseFriendship->"friendship"
        (native[0xE3].toInt() and 0xFF)!=built.language->"language"
        (native[0x2A].toInt() and 0xFF)!=0->"markings"
        readPk6U16(native,0x16)!=0->"marking flags"
        (native[0x2B].toInt() and 0xFF)!=0->"Pokérus"
        readPk6U16(native,0x0A)!=0->"held item"
        (native[0xDC].toInt() and 0xFF)!=4->"Poké Ball"
        (native[0xDF].toInt() and 0xFF)!=35->"origin game"
        readPk6U16(native,0xDA)!=30013->"met location"
        (native[0xDD].toInt() and 0xFF)!=source.level->"met level and Original Trainer gender"
        (native[0xD4].toInt() and 0xFF)!=built.metYear||
            (native[0xD5].toInt() and 0xFF)!=built.metMonth||
            (native[0xD6].toInt() and 0xFF)!=built.metDay->"met date"
        (native[0xD7].toInt() and 0xFF)!=0->"met data padding"
        (native[0x93].toInt() and 0xFF)!=1->"current handler"
        (native[0x92].toInt() and 0xFF)!=built.trainerGender->"current handler gender"
        !exactPk6StringField(native,0x78,26,built.trainerName)||handlerName!=built.trainerName->"current handler name"
        (0x94 until 0xA2).any{(native[it].toInt() and 0xFF)!=0}->"geographic history"
        (0xA3 until 0xB0).any{(native[it].toInt() and 0xFF)!=0}->"current handler affection and memory"
        (0xCB until 0xD1).any{(native[it].toInt() and 0xFF)!=0}->"Original Trainer affection and memory"
        !moves.contentEquals(source.moves)->"moves"
        !movePp.contentEquals(source.movePP)->"move PP"
        !nativePpUps.contentEquals(source.movePpUps)||!ppUps.contentEquals(source.movePpUps)->"PP-Up data"
        !evs.contentEquals(built.evs)->"EVs"
        (0 until 6).any{(native[0x24+it].toInt() and 0xFF)!=0}->"contest stats"
        (0x2C until 0x40).any{(native[it].toInt() and 0xFF)!=0}->"ribbon and training metadata"
        !ivs.contentEquals(built.ivs)->"IVs"
        (native[0xD1].toInt() and 0xFF)!=0||
            (native[0xD2].toInt() and 0xFF)!=0||
            (native[0xD3].toInt() and 0xFF)!=0->"Egg date"
        readPk6U16(native,0xD8)!=0->"Egg location"
        ((ivWord ushr 30) and 1L)!=0L->"Egg flag"
        (0 until 4).any{readPk6U16(native,0x6A+it*2)!=0}->"relearn moves"
        readPk6U16(native,0x72)!=0->"Secret Super Training flags"
        (native[0xE0].toInt() and 0xFF)!=0->"country"
        (native[0xE1].toInt() and 0xFF)!=0->"region"
        (native[0xE2].toInt() and 0xFF)!=0->"console region"
        (native[0xDE].toInt() and 0xFF)!=0->"Hyper Training flags"
        (0xE4 until native.size).any{(native[it].toInt() and 0xFF)!=0}->"trailing reserved data"
        else->null
    }
    require(mismatch==null){"The converted PK6 differs in $mismatch."}
    return built.encrypted
}

internal fun requireExactGen3BankPartySource(
    item: Gen3BankBatchItem,
    root: File,
    parsed: MainActivity.PokemonEntry?
) {
    require(item.bankFile.canonicalFile == item.bankFile &&
        item.bankFile.parentFile == root && item.bankFile.isFile &&
        item.bankFile.readBytes().contentEquals(item.bankBytes)) {
        "A selected Bank record changed after review."
    }
    require(parsed != null && parsed.checksumValid &&
        parsed.pid == item.pokemon.pid && parsed.species == item.pokemon.species &&
        parsed.isEgg == item.pokemon.isEgg) {
        "A selected Bank PK3 failed revalidation."
    }
}

internal fun requireGen3BankPartyWithdrawalBackup(
    backup: File,
    expected: ByteArray,
    kept: Boolean,
    stage: Int,
    recovery: ExactBankRecoverySet? = null
) {
    require(retainedBankBackupMatches(backup, expected, kept)) {
        when(stage) {
            0 -> "The retained Gen 3 Bank-to-party backup did not remain available."
            1 -> "The retained Gen 3 Bank-to-party backup changed before writing."
            2 -> "The retained Gen 3 Bank-to-party backup changed before Bank cleanup."
            else -> "The retained Gen 3 Bank-to-party backup changed after persistence."
        }
    }
    recovery?.let {
        require(it.matches()) {
            when(stage) {
                1 -> "A Gen 3 Bank-to-party recovery snapshot changed before writing."
                2 -> "A Gen 3 Bank-to-party recovery snapshot changed before Bank cleanup."
                else -> "A Gen 3 Bank-to-party recovery snapshot changed after persistence."
            }
        }
    }
}

internal fun requireGen3BankPartyCleanupBoundary(
    backup: File,
    expectedBackup: ByteArray,
    kept: Boolean,
    stage: Int,
    recovery: ExactBankRecoverySet,
    removed: List<Gen3BankBatchItem>,
    destinationBound: Boolean,
    destination: File,
    expectedDestination: ByteArray
) {
    requireGen3BankPartyWithdrawalBackup(
        backup, expectedBackup, kept, stage, recovery
    )
    require(destinationBound && runCatching {
        destination.isFile &&
            destination.readBytes().contentEquals(expectedDestination)
    }.getOrDefault(false)) {
        if(stage == 2) {
            "The Gen 3 party destination identity or exact staged bytes changed before Bank cleanup."
        } else {
            "The Gen 3 party destination identity or exact staged bytes changed after Bank cleanup."
        }
    }
    require(exactBankPathsAbsent(removed.map { it.bankFile })) {
        if(stage == 2) {
            "A previously removed Gen 3 Bank source reappeared before the next cleanup step."
        } else {
            "A removed Gen 3 Bank source reappeared after cleanup."
        }
    }
}

internal fun restoreExactGen3BankPartyDestination(
    file: File,
    original: ByteArray,
    staged: ByteArray?,
    writeStarted: Boolean
): ByteArray? = runCatching {
    restoreExactStagedDestination(
        file,
        original,
        staged,
        writeStarted,
        "No Generation 3 party destination write began; unknown current bytes were left untouched.",
        "The Generation 3 party destination no longer matches this transaction's staged bytes; the retained backup was left for recovery."
    )
    file.readBytes().takeIf { it.contentEquals(original) }
}.getOrNull()

internal fun finishSelectedGen1BankWithdrawal(
    recoveryFiles: List<File>,
    expected: List<ByteArray>,
    moved: Int,
    targetBox: Int,
    destination: File,
    expectedDestination: ByteArray,
    backup: File,
    expectedBackup: ByteArray,
    kept: Boolean,
    sources: List<File>,
    copyOnly: Boolean = false,
    postCleanupIdentity: () -> Boolean
): String {
    val recoveryClean=cleanupExactBankRecoverySnapshots(recoveryFiles, expected)
    require(postCleanupIdentity() &&
        destination.isFile && destination.readBytes().contentEquals(expectedDestination) &&
        retainedBankBackupMatches(backup, expectedBackup, kept) &&
        sources.size == moved &&
        (copyOnly && sources.indices.all{sources[it].isFile&&sources[it].readBytes().contentEquals(expected[it])} ||
            !copyOnly && exactBankPathsAbsent(sources)) &&
        (!recoveryClean || exactBankPathsAbsent(recoveryFiles))) {
        "The verified Gen 1 destination, Bank originals or retained destination backup changed during recovery cleanup."
    }
    return "$moved Gen 1 Pokémon ${if(copyOnly) "copied" else "moved"} to Box $targetBox and verified" +
        if(recoveryClean) "" else
            "; a Bank recovery snapshot was retained for review"
}

internal fun finishSelectedGen1BankWithdrawal(
    recoveryFiles: List<File>,
    expected: List<ByteArray>,
    moved: Int,
    targetBox: Int
): String {
    val recoveryClean=cleanupExactBankRecoverySnapshots(recoveryFiles, expected)
    return "$moved Gen 1 Pokémon moved to Box $targetBox and verified" +
        if(recoveryClean) "" else
            "; a Bank recovery snapshot was retained for review"
}

internal fun gen5BankBatchSuccessMessage(
    moved: Int,
    targetBox: Int,
    targetSlots: List<Int>,
    retainedRecovery: Boolean
): String {
    val recoveryNotice=if(retainedRecovery)
        "; one or more exact temporary Bank recoveries retained for review" else ""
    return "Withdrew $moved exact Gen 5 PK5 records to Box ${targetBox+1} • Slots ${targetSlots.joinToString(", "){(it+1).toString()}} and verified$recoveryNotice"
}

internal fun gen5BankBatchFailureMessage(
    errorMessage: String?,
    bankRestored: Boolean,
    destinationRestored: Boolean,
    recoveryCopiesClean: Boolean,
    retainedBackup: Boolean,
    allRecoveryCopiesVerified: Boolean,
    verifiedRecoveryCount: Int,
    selectedCount: Int,
    safetyBackup: File?,
    verifiedRecoveryCopies: List<Pair<*, File>>
): String {
    val recovery=when {
        bankRestored&&destinationRestored&&recoveryCopiesClean->
            "The exact Generation 5 destination and every selected PK5 Bank record were restored or kept and verified."
        bankRestored&&destinationRestored->
            "The exact Generation 5 destination and every selected PK5 Bank record were restored or kept and verified. One or more exact temporary Bank recovery snapshots changed or could not be removed safely and were retained for review."
        bankRestored&&retainedBackup->
            "Every selected PK5 Bank record was restored or kept. Destination restoration was not verified, but the exact retained destination backup verified."
        bankRestored->
            "Every selected PK5 Bank record was restored or kept, but destination restoration and its retained backup were not verified. The current destination was left untouched."
        destinationRestored&&allRecoveryCopiesVerified->
            "The exact Generation 5 destination was restored. Bank restoration was incomplete, but every exact PK5 recovery snapshot verified."
        destinationRestored&&verifiedRecoveryCount>0->
            "The exact Generation 5 destination was restored. Bank restoration was incomplete; only $verifiedRecoveryCount of $selectedCount PK5 recovery snapshots verified."
        destinationRestored->
            "The exact Generation 5 destination was restored, but Bank restoration and all PK5 recovery snapshots were not verified."
        retainedBackup&&allRecoveryCopiesVerified->
            "Destination and Bank restoration were incomplete, but the exact retained destination backup and every PK5 recovery snapshot verified."
        retainedBackup&&verifiedRecoveryCount>0->
            "Destination and Bank restoration were incomplete. The exact retained destination backup and $verifiedRecoveryCount of $selectedCount PK5 recovery snapshots verified."
        retainedBackup->
            "Destination and Bank restoration were incomplete. The exact retained destination backup verified, but no PK5 recovery snapshot did."
        allRecoveryCopiesVerified->
            "Destination and Bank restoration were incomplete. Every PK5 recovery snapshot verified, but the retained destination backup did not."
        verifiedRecoveryCount>0->
            "Destination and Bank restoration were incomplete. Only $verifiedRecoveryCount of $selectedCount PK5 recovery snapshots verified; the retained destination backup did not."
        else->
            "Automatic recovery and all retained recovery snapshots could not be verified. Keep the current destination and Bank files for review."
    }
    return (errorMessage?:"Unknown error")+"\n\n"+recovery+
        (safetyBackup?.takeIf{retainedBackup}?.let{"\n\nVerified recovery backup: ${it.name}"}?:"")+
        (verifiedRecoveryCopies.filter{it.second.exists()}.takeIf{it.isNotEmpty()}?.joinToString(
            prefix="\nVerified Bank recovery snapshots: "
        ){it.second.name}?:"")
}

internal fun finishSelectedNativeBankBatchRecoveryCleanup(
    recoveryFiles: List<File>,
    expected: List<ByteArray>
): Boolean = !cleanupExactBankRecoverySnapshots(recoveryFiles, expected)

internal fun requireNativeBankWithdrawalPostCleanup(
    generation: Int,
    destinationBound: Boolean,
    retainedRecovery: Boolean,
    recoveryFile: File,
    destination: File,
    expectedDestination: ByteArray,
    backup: File,
    expectedBackup: ByteArray,
    kept: Boolean,
    source: File
) = requireNativeBankWithdrawalPostCleanup(
    generation=generation,
    destinationBound=destinationBound,
    retainedRecovery=retainedRecovery,
    recoveryFile=recoveryFile,
    destination=destination,
    expectedDestination=expectedDestination,
    backup=backup,
    expectedBackup=expectedBackup,
    kept=kept,
    sourceAbsent=!source.exists()
)

internal fun requireNativeBankWithdrawalPostCleanup(
    generation: Int,
    destinationBound: Boolean,
    retainedRecovery: Boolean,
    recoveryFile: File,
    destination: File,
    expectedDestination: ByteArray,
    backup: File,
    expectedBackup: ByteArray,
    kept: Boolean,
    sourceAbsent: Boolean
) {
    require(destinationBound &&
        destination.isFile && destination.readBytes().contentEquals(expectedDestination) &&
        retainedBankBackupMatches(backup, expectedBackup, kept) &&
        sourceAbsent &&
        (retainedRecovery || !recoveryFile.exists())) {
        "The verified Generation $generation destination, removed Bank source or retained recovery data changed during recovery cleanup."
    }
}

internal fun requireSelectedNativeBankBatchPostCleanup(
    generation: Int,
    destinationBound: Boolean,
    retainedRecovery: Boolean,
    recoveryFiles: List<File>,
    destination: File,
    expectedDestination: ByteArray,
    backup: File,
    expectedBackup: ByteArray,
    kept: Boolean,
    sources: List<File>
) {
    require(destinationBound &&
        destination.isFile && destination.readBytes().contentEquals(expectedDestination) &&
        retainedBankBackupMatches(backup, expectedBackup, kept) &&
        exactBankPathsAbsent(sources) &&
        (retainedRecovery || exactBankPathsAbsent(recoveryFiles))) {
        "The verified Generation $generation destination, removed Bank batch or retained destination backup changed during recovery cleanup."
    }
}

internal fun restoreExactMissingStandardBankRecord(
    file: File,
    expected: ByteArray,
    cleanupAttempted: Boolean,
    recovery: File?
) {
    require(file.absoluteFile==file.canonicalFile) {
        "The Bank recovery path is unresolved or noncanonical."
    }
    if (recovery?.exists() == true) {
        require(recovery.absoluteFile==recovery.canonicalFile &&
            recovery.canonicalFile!=file.canonicalFile &&
            recovery.isFile && recovery.readBytes().contentEquals(expected)) {
            "An existing Bank recovery snapshot aliases the source, is noncanonical or changed; it was retained for review."
        }
    }
    if (file.exists()) {
        require(file.isFile && file.readBytes().contentEquals(expected)) {
            "An existing Bank path no longer matches the reviewed record; it was not overwritten."
        }
        return
    }
    require(cleanupAttempted) {
        "A Bank record disappeared before PSE attempted cleanup; its path was not overwritten."
    }
    require(file.createNewFile()) { "A Bank recovery path could not be reserved." }
    val writeFailure=runCatching { file.writeBytes(expected) }.exceptionOrNull()
    val restored=runCatching {
        file.isFile && file.readBytes().contentEquals(expected)
    }.getOrDefault(false)
    if (!restored && writeFailure!=null) {
        val partial=runCatching { if(file.isFile) file.readBytes() else null }.getOrNull()
        if(partial!=null&&partial.size<expected.size&&expected.copyOf(partial.size).contentEquals(partial)) {
            runCatching {
                require(file.absoluteFile==file.canonicalFile)
                require(file.delete()&&!file.exists())
            }
        }
    }
    require(restored) { "The restored Bank record did not reopen byte-for-byte." }
}

internal fun cleanupExactSelectedGen3BankCopies(
    temporary: List<File>,
    finalized: List<File>,
    expected: List<ByteArray>
): Boolean {
    var clean=true
    val candidates=ArrayList<Pair<File,ByteArray>>()
    temporary.forEachIndexed { index,file ->
        if(index in expected.indices)candidates.add(file to expected[index])
        else if(file.exists())clean=false
    }
    finalized.forEachIndexed { index,file ->
        if(index in expected.indices)candidates.add(file to expected[index])
        else if(file.exists())clean=false
    }
    val paths=LinkedHashMap<String,MutableList<Pair<File,ByteArray>>>()
    candidates.forEach { candidate ->
        val identity=runCatching { candidate.first.canonicalPath }.getOrNull()
        if(identity==null){
            clean=false
        }else{
            paths.getOrPut(identity){ArrayList()}.add(candidate)
        }
    }
    paths.values.forEach { references ->
        val(file,bytes)=references.first()
        val canonicalReferences=references.map { (candidate,_) ->
            runCatching {
                candidate.absoluteFile==candidate.canonicalFile
            }.getOrDefault(false)
        }.all { it }
        val expectationsMatch=references.map { (_,expected) ->
            expected.contentEquals(bytes)
        }.all { it }
        if(!canonicalReferences||!expectationsMatch){
            clean=false
            return@forEach
        }
        val removed=runCatching {
            if(file.exists()){
                require(file.isFile&&file.readBytes().contentEquals(bytes)){"A staged Gen 3 Bank copy changed; it was retained for review."}
                require(file.delete()){"An exact staged Gen 3 Bank copy could not be removed."}
            }
            require(!file.exists()){"An exact staged Gen 3 Bank copy still exists."}
        }.isSuccess
        if(!removed)clean=false
    }
    return clean
}

internal fun runSelectedStandardBankBatchReview(
    activity: android.app.Activity,
    chosen: List<File>,
    generation: Int,
    file: File,
    bound: () -> Boolean,
    storageInfo: (ByteArray) -> Triple<Int,Int,Int>?,
    bankDirectory: () -> File,
    backupsDirectory: () -> File,
    backupBaseName: () -> String,
    structurallyEmpty: (ByteArray,Int,Int,Int,Int) -> Boolean,
    recordValid: (ByteArray,Int) -> Boolean,
    nativeValid: (ByteArray) -> Boolean,
    refreshDestination: (ByteArray) -> Unit,
    retainBackup: (File,ByteArray) -> Unit,
    backupKept: (File) -> Boolean,
    showFailure: (String,String) -> Unit,
    onSuccess: (Int,Int) -> Unit,
    copyOnly: Boolean = false
) {
    val action=if(copyOnly) "Copy" else "Move"
    val operation=if(copyOnly) "copy" else "withdrawal"
    val reviewedIdentity=runCatching {
        require(file.absoluteFile==file.canonicalFile&&file.isFile)
        file.canonicalPath
    }.getOrNull()?:return showFailure(
        "Move selected",
        "The destination path is unresolved, noncanonical or unavailable. Reopen PSE Bank. Nothing was changed."
    )
    fun destinationIdentityBound()=runCatching {
        file.absoluteFile==file.canonicalFile&&file.canonicalPath==reviewedIdentity&&file.isFile&&bound()
    }.getOrDefault(false)
    val reviewedDestination=runCatching{file.readBytes()}.getOrNull()
        ?:return showFailure("Move selected","The destination save could not be reviewed. Nothing was changed.")
    if(!destinationIdentityBound())return showFailure(
        "Move selected",
        "The destination identity changed before review. Reopen PSE Bank. Nothing was changed."
    )
    val info=storageInfo(reviewedDestination)
        ?:return showFailure("Move selected","PSE could not resolve this save's PC storage. Nothing was changed.")
    val(boxOffset,slotCount,maxSpecies)=info
    val labels=(0 until slotCount/30).map{box->
        val empty=(0 until 30).count{slot->
            val global=box*30+slot
            global<slotCount&&structurallyEmpty(reviewedDestination,boxOffset,slotCount,maxSpecies,global)
        }
        "Box ${box+1} • $empty structurally empty slot${if(empty==1)"" else "s"}"
    }.toTypedArray()
    android.app.AlertDialog.Builder(activity).setTitle("$action ${chosen.size} Pokémon to which box?")
        .setItems(labels){_,which->
            val current=runCatching{file.readBytes()}.getOrNull()
            if(current==null||!destinationIdentityBound()||!current.contentEquals(reviewedDestination)){
                showFailure("Move selected","The reviewed destination identity or bytes changed. Reopen PSE Bank. Nothing was changed.")
                return@setItems
            }
            val slots=(0 until 30).map{which*30+it}.filter{
                it<slotCount&&structurallyEmpty(current,boxOffset,slotCount,maxSpecies,it)
            }.take(chosen.size)
            if(slots.size!=chosen.size){
                showFailure("Move selected","Box ${which+1} no longer has enough structurally empty slots. Nonzero records were left unchanged.")
                return@setItems
            }
            val reviewedSources=try{
                val directory=bankDirectory()
                require(directory.absoluteFile==directory.canonicalFile&&directory.isDirectory){
                    "The Generation $generation PSE Bank directory is unresolved, noncanonical or unavailable."
                }
                val root=directory.canonicalFile
                val paths=chosen.map{selected->
                    require(selected.absoluteFile==selected.canonicalFile){
                        "A selected Bank path is unresolved or noncanonical."
                    }
                    selected.canonicalFile
                }
                require(paths.distinct().size==paths.size){"The same Bank record was selected more than once."}
                paths.map{selected->
                    require(selected.parentFile==root&&selected.isFile&&selected.extension.equals("pk$generation",true)){
                        "A selected Bank path is outside the Generation $generation PSE Bank."
                    }
                    val raw=selected.readBytes()
                    require(recordValid(raw,maxSpecies)){"A selected Bank Pokémon failed its native size or checksum."}
                    raw.copyOf()
                }
            }catch(error:Exception){
                showFailure("Move selected",(error.message?:"The selected Bank records could not be reviewed.")+" Nothing was changed.")
                return@setItems
            }
            val destinations=slots.joinToString(", "){slot->"Box ${slot/30+1} • Slot ${slot%30+1}"}
            android.app.AlertDialog.Builder(activity).setTitle("Confirm PSE Bank batch $operation")
                .setMessage("Generation $generation PSE $operation\n\nDestination slots: $destinations\n\nThe exact selected Bank bytes and destination save are bound to this review. No conversion or Legalise change occurs. "+
                    if(copyOnly) "Every selected Bank original remains byte-for-byte unchanged. This is not an official trade, Pokémon Bank or HOME transfer, legality certification, or verified provenance. Cancel leaves every file unchanged."
                    else "Bank records are removed only after the destination and retained recovery verify. This is not an official trade, Pokémon Bank or HOME transfer, legality certification, or verified provenance. Cancel leaves every file unchanged.")
                .setPositiveButton("$action and verify"){_,_->
                    val original=runCatching{file.readBytes()}.getOrNull()
                    if(original==null||!destinationIdentityBound()||!original.contentEquals(reviewedDestination)){
                        showFailure("Move selected","The reviewed destination identity or bytes changed. Reopen PSE Bank. Nothing was changed.")
                        return@setPositiveButton
                    }
                    val result=executeSelectedStandardBankBatch(
                        chosen,generation,which,slots,reviewedSources,file,original,bankDirectory(),backupsDirectory(),backupBaseName(),
                        boxOffset,slotCount,232,bound,
                        {data,slot->structurallyEmpty(data,boxOffset,slotCount,maxSpecies,slot)},
                        {raw->recordValid(raw,maxSpecies)},nativeValid,refreshDestination,retainBackup,backupKept,copyOnly
                    )
                    result.failure?.let{showFailure("$action selected failed",it);return@setPositiveButton}
                    onSuccess(result.moved,which)
                    result.notice?.let{
                        showFailure("$action selected completed with retained recovery",it)
                    }
                }.setNegativeButton("Cancel",null).show()
        }.setNegativeButton("Cancel",null).show()
}

internal fun executeSelectedStandardBankBatch(
    chosen: List<File>,
    generation: Int,
    targetBox: Int,
    plannedSlots: List<Int>,
    reviewedSources: List<ByteArray>,
    file: File,
    original: ByteArray,
    bankDirectory: File,
    backupsDirectory: File,
    backupBaseName: String,
    boxOffset: Int,
    slotCount: Int,
    recordSize: Int,
    bound: () -> Boolean,
    structurallyEmpty: (ByteArray,Int) -> Boolean,
    recordValid: (ByteArray) -> Boolean,
    nativeValid: (ByteArray) -> Boolean,
    refreshDestination: (ByteArray) -> Unit,
    retainBackup: (File,ByteArray) -> Unit,
    backupKept: (File) -> Boolean,
    copyOnly: Boolean = false
): PseSelectedBankBatchResult {
    var writeStarted=false
    var cleanupAttempted=false
    var safetyBackup:File?=null
    var stagedDestination:ByteArray?=null
    var destinationIdentity:String?=null
    fun destinationMatches(expected:ByteArray):Boolean {
        val identity=destinationIdentity?:return false
        return runCatching {
            file.absoluteFile==file.canonicalFile&&file.canonicalPath==identity&&file.isFile&&
                bound()&&file.readBytes().contentEquals(expected)
        }.getOrDefault(false)
    }
    val sources=ArrayList<File>()
    val sourceBytes=ArrayList<ByteArray>()
    val bankRecoveries=ArrayList<File>()
    val removed=ArrayList<File>()
    try {
        require(chosen.isNotEmpty()){"No Bank records are selected."}
        require(generation in 6..7&&nativeValid(original)){"The loaded save does not match this PSE Bank generation."}
        require(file.absoluteFile==file.canonicalFile&&file.isFile){
            "The Generation $generation destination path is unresolved, noncanonical or unavailable."
        }
        destinationIdentity=file.canonicalPath
        require(targetBox in 0 until (slotCount/30)){"The selected destination box is unavailable."}
        require(plannedSlots.size==chosen.size&&reviewedSources.size==chosen.size&&
            plannedSlots.distinct().size==plannedSlots.size&&plannedSlots.all{it in 0 until slotCount&&it/30==targetBox&&structurallyEmpty(original,it)}){
            "The reviewed destination slots changed or are no longer structurally empty."
        }
        require(bankDirectory.absoluteFile==bankDirectory.canonicalFile&&bankDirectory.isDirectory){
            "The Generation $generation PSE Bank directory is unresolved, noncanonical or unavailable."
        }
        val root=bankDirectory.canonicalFile
        chosen.forEachIndexed { index,selected ->
            require(selected.absoluteFile==selected.canonicalFile){
                "A selected Bank path is unresolved or noncanonical."
            }
            val exact=selected.canonicalFile
            require(exact.parentFile==root&&exact.isFile&&exact.extension.equals("pk$generation",true)){"A selected Bank record is outside the Generation $generation PSE Bank."}
            require(exact !in sources){"The same Bank record was selected more than once."}
            val raw=exact.readBytes()
            require(raw.contentEquals(reviewedSources[index])&&recordValid(raw)){"A selected Bank Pokémon changed after review or failed its native size or PK checksum."}
            sources.add(exact)
            sourceBytes.add(raw)
        }
        require(destinationMatches(original)){"The destination identity or bytes changed before staging."}
        val work=original.copyOf()
        sourceBytes.forEachIndexed { index,raw -> raw.copyInto(work,boxOffset+plannedSlots[index]*recordSize) }
        refreshDestination(work)
        require(nativeValid(work)){"The staged destination failed native checksum validation."}
        sourceBytes.forEachIndexed { index,raw ->
            val off=boxOffset+plannedSlots[index]*recordSize
            require(work.copyOfRange(off,off+recordSize).contentEquals(raw)&&recordValid(raw)){"A staged Bank Pokémon did not verify exactly."}
        }
        require(backupsDirectory.absoluteFile==backupsDirectory.canonicalFile&&backupsDirectory.isDirectory){
            "The destination backup directory is unresolved, noncanonical or unavailable."
        }
        val backup=File.createTempFile(backupBaseName+if(copyOnly) "_PreSelectedBankCopy_" else "_PreSelectedBankMove_",".backup",backupsDirectory)
        safetyBackup=backup
        require(backup.absoluteFile==backup.canonicalFile&&backup.parentFile==backupsDirectory){
            "The destination recovery backup was not created at its canonical directory identity."
        }
        backup.writeBytes(original)
        retainBackup(backup,original)
        require(retainedBankBackupMatches(backup,original,backupKept(backup))){"The exact kept destination recovery backup did not verify."}
        sourceBytes.forEachIndexed { index,raw ->
            val recovery=File.createTempFile("PSE_Selected_PK${generation}_BankRecovery_",".tmp",bankDirectory)
            bankRecoveries.add(recovery)
            require(recovery.absoluteFile==recovery.canonicalFile&&recovery.parentFile==bankDirectory){
                "Bank recovery snapshot ${index+1} was not created at its canonical directory identity."
            }
            recovery.writeBytes(raw)
            require(recovery.isFile&&recovery.readBytes().contentEquals(raw)){"Bank recovery snapshot ${index+1} did not verify."}
        }
        fun exactUniqueRecords(files: List<File>): Boolean {
            if(files.size!=sourceBytes.size)return false
            val identities=files.map { candidate ->
                runCatching {
                    require(candidate.absoluteFile==candidate.canonicalFile)
                    candidate.canonicalPath
                }.getOrNull()
            }
            if(identities.any { it==null }||identities.filterNotNull().distinct().size!=files.size)return false
            val exactMatches=files.indices.map { index ->
                runCatching {
                    files[index].absoluteFile==files[index].canonicalFile&&
                        files[index].canonicalPath==identities[index]&&
                        files[index].isFile&&
                        files[index].readBytes().contentEquals(sourceBytes[index])
                }.getOrDefault(false)
            }
            return exactMatches.all { it }
        }
        fun sourcesValid(): Boolean = exactUniqueRecords(sources)
        fun recoveriesValid(): Boolean = exactUniqueRecords(bankRecoveries)
        require(destinationMatches(original)&&sourcesValid()&&
            retainedBankBackupMatches(backup,original,backupKept(backup))&&recoveriesValid()){
            "The destination, Bank records or retained recovery snapshots changed before writing."
        }
        stagedDestination=work.copyOf()
        writeStarted=true
        file.writeBytes(work)
        val verify=file.readBytes()
        require(destinationMatches(work)&&verify.contentEquals(work)&&nativeValid(verify)){"The persisted destination or native checksums did not verify."}
        sourceBytes.forEachIndexed { index,raw ->
            val off=boxOffset+plannedSlots[index]*recordSize
            val actual=verify.copyOfRange(off,off+recordSize)
            require(actual.contentEquals(raw)&&recordValid(actual)){"A ${if(copyOnly) "copied" else "moved"} Pokémon did not verify after persistence."}
        }
        require(sourcesValid()&&recoveriesValid()){
            "A Bank record or retained recovery snapshot changed after destination verification."
        }
        if(!copyOnly){
            cleanupAttempted=true
            sources.forEachIndexed { index,source ->
                require(destinationMatches(work)&&nativeValid(work)&&
                    retainedBankBackupMatches(backup,original,backupKept(backup))&&recoveriesValid()&&
                    exactBankPathsAbsent(removed)&&source.absoluteFile==source.canonicalFile&&source.isFile&&
                    source.readBytes().contentEquals(sourceBytes[index])){
                    "The verified destination, source record or retained recovery changed before Bank cleanup."
                }
                require(source.delete()&&!source.exists()){"A Bank record could not be removed after destination verification."}
                removed.add(source)
            }
        }
        require(destinationMatches(work)&&nativeValid(work)&&
            retainedBankBackupMatches(backup,original,backupKept(backup))&&
            (copyOnly&&removed.isEmpty()&&sourcesValid()||!copyOnly&&removed.size==sources.size&&exactBankPathsAbsent(removed))&&
            recoveriesValid()){
            "The verified destination, Bank originals or retained recovery snapshots changed after persistence."
        }
        val bankRecoveryClean=cleanupExactBankRecoverySnapshots(
            bankRecoveries,sourceBytes
        )
        require(destinationMatches(work)&&nativeValid(work)&&
            retainedBankBackupMatches(backup,original,backupKept(backup))&&
            (copyOnly&&removed.isEmpty()&&sourcesValid()||!copyOnly&&removed.size==sources.size&&exactBankPathsAbsent(removed))&&
            (!bankRecoveryClean||exactBankPathsAbsent(bankRecoveries))){
            "The verified destination, Bank originals or retained destination backup changed during recovery cleanup."
        }
        return PseSelectedBankBatchResult(
            moved=sources.size,
            notice=if(bankRecoveryClean) null else
                "The verified destination and selected Bank ${if(copyOnly) "copies" else "removals"} completed, but one or more exact temporary recovery snapshots could not be removed safely. Changed or unremovable snapshots were retained for review."
        )
    } catch(error:Exception) {
        val bankRestored=runCatching {
            restoreExactBankRecords(sources,sourceBytes,bankRecoveries,cleanupAttempted)
            true
        }.getOrDefault(false)
        val destinationRestored=runCatching {
            restoreExactStagedDestination(
                file,original,stagedDestination,writeStarted,
                "No Generation $generation destination write began; unknown current bytes were left untouched.",
                "The Generation $generation destination no longer matches this batch's staged bytes; the retained backup was left for recovery."
            )
            val restored=file.readBytes()
            require(destinationMatches(original)&&restored.contentEquals(original)&&nativeValid(restored)){
                "The exact destination could not be restored or verified at its reviewed identity."
            }
            true
        }.getOrDefault(false)
        if(bankRestored&&destinationRestored) {
            cleanupExactBankRecoverySnapshots(bankRecoveries,sourceBytes)
        }
        val recovery=when {
            bankRestored&&destinationRestored->"The exact destination and every Bank record were restored or kept and verified."
            bankRestored->"Every Bank record was restored or kept, but destination recovery was not verified. Use the retained destination backup before editing again."
            destinationRestored->"The exact destination was restored, but Bank recovery was not verified. Keep every Bank recovery snapshot for review."
            else->"Automatic recovery could not be fully verified. Keep the retained destination backup and every Bank recovery snapshot for review."
        }
        val recoveryNames=bankRecoveries.filter{it.exists()}.joinToString(", "){it.name}
        return PseSelectedBankBatchResult(
            failure=(error.message?:"Unknown error")+"\n\n"+recovery+
                (safetyBackup?.let{"\n\nRecovery backup: ${it.name}"}?:"")+
                (if(recoveryNames.isNotEmpty())"\nBank recovery snapshots: $recoveryNames" else "")
        )
    }
}
