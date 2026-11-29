package com.example.pokemonsavemanager

internal fun gen5ToGen6Pk6Mismatch(
    actual:MainActivity.PokemonEntry,
    source:MainActivity.PokemonEntry,
    expectedPid:Long,
    actualHandlerName:String,
    expectedHandlerName:String,
    expectedMarkingValue:Int,
    actualPpUps:IntArray,
    expectedPpUps:IntArray
):String?=when {
    !actual.checksumValid->"checksum"
    actual.isEgg->"Egg flag"
    actual.species!=source.species->"species"
    actual.pid!=expectedPid->"PID"
    actual.tid!=source.tid->"Trainer ID"
    actual.sid!=source.sid->"Secret ID"
    actual.nickname!=source.nickname->"nickname"
    actual.isNicknamed!=source.isNicknamed->"nickname flag"
    actual.otName!=source.otName->"Original Trainer name"
    actual.experience!=source.experience->"experience"
    actual.ability!=source.ability->"ability"
    actual.abilityNumber!=source.abilityNumber->"ability slot"
    actual.nature!=source.nature->"nature"
    actual.gender!=source.gender->"gender"
    actual.form!=source.form->"form"
    actual.shiny!=source.shiny->"shiny state"
    actual.fatefulEncounter!=source.fatefulEncounter->"fateful encounter flag"
    actual.heldItem!=0->"held item"
    actual.friendship!=source.friendship->"friendship"
    actual.currentHandler!=1->"current handler"
    actualHandlerName!=expectedHandlerName->"current handler name"
    actual.markingValue!=expectedMarkingValue->"markings"
    !actual.moves.contentEquals(source.moves)->"moves"
    !actual.movePP.contentEquals(source.movePP)->"move PP"
    !actualPpUps.contentEquals(expectedPpUps)->"PP-Up data"
    !actual.evs.contentEquals(source.evs)->"EVs"
    !actual.ivs.contentEquals(source.ivs)->"IVs"
    actual.pokerusDays!=source.pokerusDays->"Pokérus days"
    actual.pokerusStrain!=source.pokerusStrain->"Pokérus strain"
    !actual.relearnMoves.all{it==0}->"relearn moves"
    actual.eggLocation!=0->"Egg location"
    actual.metLocation!=30001->"met location"
    actual.ball!=source.ball->"Ball"
    actual.metLevel!=source.metLevel->"met level"
    actual.otGender!=source.otGender->"Original Trainer gender"
    actual.originGame!=source.originGame->"origin game"
    actual.language!=source.language->"language"
    actual.eggYear!=source.eggYear->"Egg year"
    actual.eggMonth!=source.eggMonth->"Egg month"
    actual.eggDay!=source.eggDay->"Egg day"
    actual.metYear!=source.metYear->"met year"
    actual.metMonth!=source.metMonth->"met month"
    actual.metDay!=source.metDay->"met day"
    else->null
}
