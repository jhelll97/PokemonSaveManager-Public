package com.example.pokemonsavemanager

internal fun MainActivity.gen5BackwardBlocker(
    p:MainActivity.PokemonEntry,
    targetGeneration:Int,
    maxSpecies:Int
):String?=when{
    !p.checksumValid->"The source PK5 checksum is invalid."
    p.species !in 1..maxSpecies->"Species #${p.species} did not exist in Generation $targetGeneration."
    p.form!=0->"This form has no verified native Generation $targetGeneration representation."
    p.isEgg->"Egg state cannot be represented safely by this backward conversion."
    p.heldItem!=0->"Held item #${p.heldItem} uses a Generation 5 item ID and has no verified Generation $targetGeneration mapping."
    p.fatefulEncounter->"Fateful-event provenance cannot be represented in Generation $targetGeneration."
    p.moves.indices.any{i->p.moves[i]==0&&p.movePP[i]!=0}->"An empty move slot contains PP data that Generation $targetGeneration cannot preserve."
    p.language!=2->"Only English source text has a verified mapping to the native Generation $targetGeneration character table."
    p.nickname.length>10||p.nickname.any{encodeGen1Char(it)==null}->"The nickname cannot be represented in native Generation $targetGeneration text."
    p.otName.length>10||p.otName.any{encodeGen1Char(it)==null}->"The Original Trainer name cannot be represented in native Generation $targetGeneration text."
    p.evs.size<6||p.evs.any{it !in 0..255}->"The EV data is outside the Generation 5 per-stat range."
    p.ivs.size<6||p.ivs.any{it !in 0..31}->"The IV data is invalid."
    p.experience !in 0..0xFFFFFFL->"Experience is outside the Generation $targetGeneration record range."
    else->null
}
