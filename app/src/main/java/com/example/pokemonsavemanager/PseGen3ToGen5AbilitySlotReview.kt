package com.example.pokemonsavemanager

internal data class PseGen3ToGen5AbilitySlotReview(
    val abilityId:Int,
    val destinationSlot:Int,
    val legalised:Boolean
)

internal fun MainActivity.reviewPseGen3AbilitySlot(
    targetGeneration:Int,
    source:MainActivity.PokemonEntry,
    shown:MainActivity.PokemonEntry,
    sourceBinding:PseBankSourceBinding,
    bank:ByteArray,
    onLegalise:(MainActivity.PokemonEntry)->Unit
):PseGen3ToGen5AbilitySlotReview?{
    val sourceAbility=canonicalGen3AbilityId(source.species,source.abilityNumber)?:run{
        showDialog("Gen 3 → Gen $targetGeneration blocked",
            "Canonical Generation 3 ability-slot data is unavailable for species #${source.species} in source slot ${source.abilityNumber}.\n\nThe Bank record and destination were left unchanged.")
        return null
    }
    val destinationSlot=canonicalGen3DestinationAbilitySlot(source.species,source.abilityNumber)?:run{
        showDialog("Gen 3 → Gen $targetGeneration blocked",
            "Canonical Generation 3 ability-slot data is unavailable for species #${source.species}.\n\nThe Bank record and destination were left unchanged.")
        return null
    }
    val legalised=shown.abilityNumber==destinationSlot&&shown.abilityNumber!=source.abilityNumber
    if(destinationSlot!=source.abilityNumber&&!legalised){
        showPseGen3AbilitySlotLegaliseDialog(this,targetGeneration,source.abilityNumber,destinationSlot,sourceAbility){
            if(!sourceBinding.matches(bank,true))
                showDialog("Gen 3 → Gen $targetGeneration","The selected Bank identity changed after Legalise review. Nothing was changed.")
            else onLegalise(shown.copy(abilityNumber=destinationSlot))
        }
        return null
    }
    if(destinationSlot==source.abilityNumber&&shown.abilityNumber!=source.abilityNumber){
        showDialog("Gen 3 → Gen $targetGeneration","The source PK3 ability slot changed after Legalise review. Nothing was changed.")
        return null
    }
    return PseGen3ToGen5AbilitySlotReview(sourceAbility,destinationSlot,legalised)
}

internal fun pseGen3ToGen5PidLegaliseMessage(abilitySlotLegalised:Boolean):String=
    "The ${if(abilitySlotLegalised)"reviewed canonical destination" else "saved PK3"} ability slot conflicts with PID parity. PSE can preserve that reviewed slot by changing the PID while preserving nature, gender and shiny state. The reviewed direct Gen 5 conversion will show the final PID. Cancel leaves the Bank record and destination unchanged."

internal fun pseGen3ToGen5PidNotice(
    source:MainActivity.PokemonEntry,
    converted:MainActivity.PokemonEntry,
    abilitySlotLegalised:Boolean
):String=if(converted.pid==source.pid)"PID preserved." else
    "PID: ${"%08X".format(source.pid)} → ${"%08X".format(converted.pid)} to preserve the reviewed ${if(abilitySlotLegalised)"canonical destination" else "recorded"} ability slot, nature, gender and shiny state in native PK5."
