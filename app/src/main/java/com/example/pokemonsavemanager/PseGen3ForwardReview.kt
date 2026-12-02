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

internal fun pseGen3AbilityReviewLine(
    source:MainActivity.PokemonEntry,
    destinationAbilityId:Int,
    destinationGeneration:Int
):String=if(source.ability==0)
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
    append(pseGen3AbilityReviewLine(source,abilityId,7))
    append("Nickname flag: native PK7 value is ${if(converted.isNicknamed)"set" else "clear"} after comparison with the exact Generation 3 species name.\n")
    append("Current PP: ${source.movePP.joinToString("/")} is stored unchanged in native PK7.\n")
    append("Markings: native Gen 3 one-bit value 0x$sourceMarkingsHex → Gen 7 blue marking states 0x$destinationMarkingsHex.\n")
    append("Language: native Gen 3 ID ${source.language} is stored unchanged in native PK7.\n")
    append("Origin: ${requireNotNull(gen3CompatibleOriginTitle(source.originGame))} (ID ${source.originGame}) is stored unchanged in native PK7.\n")
    append("Met level: native Gen 3 value ${source.metLevel} is stored unchanged in native PK7.\n")
    append("Required Gen 7 changes: held items and Eggs are blocked; current handler becomes $trainerName ($trainerGender); current-handler friendship starts at species base friendship $baseFriendship; original OT friendship remains ${source.friendship}; met location becomes transfer marker 30001 with today's conversion date; Egg location, relearn moves and geographic fields start empty. Gen 3 contest data, ribbons and original met/egg details are not represented by this bounded PK7 conversion.\n\n")
    append("This is a PSE conversion, not an in-game trade or a claim of official transfer provenance. The source save stays unchanged. PSE writes only one structurally empty native Gen 7 slot; nonzero destination records remain unchanged. The exact Gen 3 Bank record remains until a verified recovery backup is retained and the reviewed PK7, Pokédex update, checksums and reopened destination all verify.")
}
