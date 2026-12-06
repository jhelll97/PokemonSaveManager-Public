package com.example.pokemonsavemanager

import android.app.AlertDialog

internal fun MainActivity.showPseGen3ToGen5DestinationReview(
    source:MainActivity.PokemonEntry,
    converted:MainActivity.PokemonEntry,
    abilitySlotLegalised:Boolean,
    destinationLabel:String,
    transferLabel:String,
    canTransfer:()->Boolean,
    onTransfer:()->Unit
){
    val oldPid="%08X".format(source.pid)
    val newPid="%08X".format(converted.pid)
    val pidLine=if(source.pid==converted.pid)"PID remains $oldPid." else
        "PID changes $oldPid → $newPid only to preserve the reviewed ability slot, nature, gender and shiny state in native PK5."
    val preview=buildString{
        append("Final PSE Gen 3 → Gen 5 destination review\n\n")
        append(destinationLabel).append(" The slot is structurally empty; existing and nonzero destination records remain unchanged.\n\n")
        append("Ball: exact Generation 3 ball ID ${source.ball} is preserved in the native PK5.\n")
        append(pidLine).append('\n')
        if(abilitySlotLegalised)append("Ability Legalise remains explicitly selected: effective canonical ability #${converted.ability} is written in native Gen 5 slot ${converted.abilityNumber}; the exact PK3 stored slot remains unchanged in the source Bank record.\n")
        else append(pseGen3AbilityReviewLine(source,converted.ability,5))
        append(pseGen3ToGen5MarkingReviewLine(source.markingValue))
        append("The previously reviewed met-location conversion, conversion date, represented fields, Pokédex update and checksum scope are unchanged. Cancel leaves the exact Bank record and destination byte-for-byte unchanged.\n\n")
        append("This is a PSE conversion, not an in-game trade or a claim of official transfer provenance. The exact Gen 3 Bank record remains until the chosen PK5, retained recovery data, Pokédex state, checksums and reopened destination all verify.")
    }
    var consumed=false
    AlertDialog.Builder(this).setTitle("${source.nickname.ifBlank{"Pokémon #${source.species}"}} • Gen 3 → Gen 5")
        .setMessage(preview).setPositiveButton(transferLabel){_,_->
            if(consumed||!canTransfer()){
                showDialog("Gen 3 → Gen 5","The destination identity, Bank record or selected slot changed, or this transfer was already submitted. Nothing was changed.")
                return@setPositiveButton
            }
            consumed=true
            onTransfer()
        }.setNegativeButton("Cancel",null).show()
}
