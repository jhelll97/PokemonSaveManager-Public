package com.example.pokemonsavemanager

internal fun pseGen3MarkingBlocker(markingValue:Int):String?=
    if(markingValue in 0..0x0F)null else
        "The source marking value 0x${"%02X".format(markingValue)} contains bits outside the four native Generation 3 markings.\n\nNothing was changed."

internal fun pseGen3ToGen6MarkingReviewLine(markingValue:Int):String=
    "Markings: native Gen 3 one-bit value 0x${"%02X".format(markingValue)} remains the same four one-bit markings in native PK6.\n"

internal fun pseGen3ToGen5MarkingReviewLine(markingValue:Int):String=
    "Markings: native Gen 3 one-bit value 0x${"%02X".format(markingValue)} remains the same four one-bit markings in native PK5.\n"

internal fun pseGen3ToGen4MarkingReviewLine(markingValue:Int):String=
    "Markings: native Gen 3 one-bit value 0x${"%02X".format(markingValue)} remains the same four one-bit markings in native PK4.\n"

internal fun buildPseGen3ToGen4Review(
    source:MainActivity.PokemonEntry,
    conversionSource:MainActivity.PokemonEntry,
    plan:MainActivity.Gen3ToGen4Plan,
    ballLegalised:Boolean,
    originTitle:String,
    ballName:String
):String=buildString{
    val oldMet=if(conversionSource.metLocation==0)"none" else "#${conversionSource.metLocation}"
    val pidLegalised=plan.pidLegalised
    append("PSE Bank conversion preview\n\n")
    append("Preserved: species, ${if(pidLegalised)"PID after explicit ability-parity Legalise" else "PID"}, shiny state, gender, nature, OT/TID/SID, nickname, EXP, friendship, IVs, EVs, moves, current PP, PP Ups, Pokérus, markings and fateful-encounter marker (${conversionSource.fatefulEncounter}). The marker is retained as source data, not verified event provenance.\n")
    if(ballLegalised)append("This PK3 stores ball ID 0, which has no native Generation 4 ball mapping. PSE can map it to Poké Ball ID 4 only after your explicit choice. This changes destination metadata and does not claim an official migration, legality certification or verified provenance. Cancel leaves the Bank record and destination unchanged.\n")
    else append("Ball: exact Generation 3 ball ID ${conversionSource.ball} ($ballName) is preserved in the native conversion.\n")
    append("Origin preserved: $originTitle (ID ${conversionSource.originGame}).\n")
    if(pidLegalised)append("PID: ${"%08X".format(conversionSource.pid)} → ${"%08X".format(plan.pid)}. The saved ability slot, nature, gender and shiny state are preserved.\n")
    append('\n')
    append(pseGen3AbilityReviewLine(source,plan.meta.abilityId,4,conversionSource.abilityNumber))
    append(pseGen3ToGen4MarkingReviewLine(source.markingValue))
    append("Level: ${plan.level}, derived from the preserved EXP.\n")
    append("Required migration difference: Gen 3 met location $oldMet becomes Gen 4 Pal Park location #55 with migration date 20${plan.metYear.toString().padStart(2,'0')}-${plan.metMonth.toString().padStart(2,'0')}-${plan.metDay.toString().padStart(2,'0')}.\n\n")
    append("This is a PSE Bank conversion using Gen 4-compatible migration semantics. It is not an in-game trade and does not claim official transfer provenance. The source save stays unchanged. Exact retained destination and Bank recovery snapshots are required before writing and remain byte-bound through final Bank cleanup; failure restores both sides independently.")
}

internal fun pseGen3ForwardTextBlocker(raw:ByteArray):String? {
    if(raw.size!=80)return "The preserved Gen 3 Bank record has an unexpected size."
    val language=raw[0x12].toInt() and 0xFF
    if(language!=2)return "Language ID $language uses a PK3 text table that this direct route cannot decode exactly. PSE will not transliterate the nickname or Original Trainer name."
    fun field(offset:Int,length:Int,label:String):String? {
        var first=-1
        var last=-1
        for(index in 0 until length) {
            val value=raw[offset+index].toInt() and 0xFF
            if(value==0xFF)break
            val supported=value==0x00||value in 0xA1..0xAE||value in 0xB4..0xB6||
                value==0xB8||value==0xBA||value in 0xBB..0xEE
            if(!supported)return "The source $label contains unsupported native byte 0x${"%02X".format(value)}. PSE will not replace or normalize it."
            if(first<0)first=value
            last=value
        }
        if(first==0x00||last==0x00)return "The source $label contains leading or trailing native spaces that the current PK3 parser cannot preserve exactly. PSE will not trim them."
        return null
    }
    return field(8,10,"nickname")?:field(0x14,7,"Original Trainer name")
}

internal fun pseGen3AbilityReviewLine(
    source:MainActivity.PokemonEntry,
    destinationAbilityId:Int,
    destinationGeneration:Int,
    destinationAbilitySlot:Int=source.abilityNumber
):String=if(destinationAbilitySlot!=source.abilityNumber)
    "Ability Legalise: source PK3 stored slot ${source.abilityNumber} has no canonical ability for this species; effective canonical ability #$destinationAbilityId → native Gen $destinationGeneration slot $destinationAbilitySlot after explicit review. The source PK3 remains unchanged.\n"
else if(source.ability==0)
    "Ability: source slot ${source.abilityNumber}, raw PK3 ability ID 0 was resolved from canonical Generation 3 species data → ability #$destinationAbilityId stored unchanged in Gen $destinationGeneration.\n"
else
    "Ability: source slot ${source.abilityNumber}, canonical Generation 3 ability #$destinationAbilityId is stored unchanged in Gen $destinationGeneration.\n"

internal fun buildPseGen3ToGen7Review(
    source:MainActivity.PokemonEntry,
    conversionSource:MainActivity.PokemonEntry,
    converted:MainActivity.PokemonEntry,
    speciesName:String,
    abilityId:Int,
    baseFriendship:Int,
    baseFriendshipLegalised:Boolean,
    trainerName:String,
    trainerGender:String,
    destinationLabel:String?=null
):String=buildString{
    val oldPid="%08X".format(source.pid);val newPid="%08X".format(converted.pid)
    val pidNote=if(source.pid==converted.pid)"PID remains $oldPid." else
        "PID changes $oldPid → $newPid only to preserve the reviewed ${if(source.shiny)"shiny" else "non-shiny"} state under the Gen 7 threshold."
    val sourceMarkingsHex="%02X".format(source.markingValue)
    val destinationMarkingsHex="%04X".format(converted.markingValue)
    append("PSE Bank conversion preview\n\n")
    destinationLabel?.let{append(it).append(" The slot is structurally empty; nonzero destination records remain unchanged.\n\n")}
    append("Preserved: species ($speciesName), TID/SID, nickname, OT name and OT gender, EXP, nature, gender, shiny state, fateful-encounter marker (${conversionSource.fatefulEncounter}), moves, current PP, PP Ups, IVs, EVs, Pokérus, markings, language and source title. The marker is retained as source data, not verified event provenance.\n")
    append(pseGen3BallReviewLine(source.ball,conversionSource.ball,7))
    append("$pidNote\n")
    append(pseGen3AbilityReviewLine(source,abilityId,7,conversionSource.abilityNumber))
    append("Nickname flag: native PK7 value is ${if(converted.isNicknamed)"set" else "clear"} after comparison with the exact Generation 3 species name.\n")
    append("Current PP: ${source.movePP.joinToString("/")} is stored unchanged in native PK7.\n")
    append("Markings: native Gen 3 one-bit value 0x$sourceMarkingsHex → Gen 7 blue marking states 0x$destinationMarkingsHex.\n")
    append("Language: native Gen 3 ID ${source.language} is stored unchanged in native PK7.\n")
    append("Origin: ${requireNotNull(gen3CompatibleOriginTitle(source.originGame))} (ID ${source.originGame}) is stored unchanged in native PK7.\n")
    append("Met level: native Gen 3 value ${source.metLevel} is stored unchanged in native PK7.\n")
    val friendshipReview=if(baseFriendshipLegalised)
        "current-handler friendship is explicitly Legalised to exact source friendship $baseFriendship; original OT friendship remains ${source.friendship} in its separate native field"
    else "current-handler friendship starts at species base friendship $baseFriendship; original OT friendship remains ${source.friendship}"
    append("Required Gen 7 changes: held items and Eggs are blocked; current handler becomes $trainerName ($trainerGender); $friendshipReview; met location becomes transfer marker 30001 with today's conversion date; Egg location, relearn moves and geographic fields start empty. Gen 3 contest data, ribbons and original met/egg details are not represented by this bounded PK7 conversion.\n\n")
    append("This is a PSE conversion, not an in-game trade or a claim of official transfer provenance. The source save stays unchanged. PSE writes only one structurally empty native Gen 7 slot; nonzero destination records remain unchanged. The exact Gen 3 Bank record remains until a verified recovery backup is retained and the reviewed PK7, Pokédex update, checksums and reopened destination all verify.")
}
