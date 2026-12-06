package com.example.pokemonsavemanager

internal fun MainActivity.gen7BackwardBlocker(
    p:MainActivity.PokemonEntry,
    confirmedFormPlan:MainActivity.Gen7ToOlderFormPlan?,
    targetGeneration:Int,
    maxSpecies:Int
):String?=when{
    !p.checksumValid->"The source PK7 checksum is invalid."
    p.species !in 1..maxSpecies->"Species #${p.species} did not exist in Generation $targetGeneration."
    p.form!=0&&!(targetGeneration==2&&p.species==201&&p.form in 0..25)&&confirmedFormPlan!=gen7ToOlderBaseFormPlan(p)->
        if(targetGeneration==2)"Selected form has no reviewed Generation 2 mapping. Documented Alolan, Pikachu and Mega forms open a cancellable base-form Legalise review; Unown A–Z retains its exact native Generation 2 letter."
        else "Selected form has no reviewed Generation 1 mapping. Documented Alolan, Pikachu and Mega forms open a cancellable base-form Legalise review."
    p.isEgg->"Egg state cannot be represented safely by this backward conversion."
    p.heldItem!=0->"Held item #${p.heldItem} uses a Generation 7 item ID and has no verified Generation $targetGeneration mapping."
    p.fatefulEncounter->"Fateful-event provenance cannot be represented in Generation $targetGeneration."
    p.hyperTrainFlags!=0->"Hyper Training flags 0x${"%02X".format(p.hyperTrainFlags)} have no Generation $targetGeneration representation and would change effective-stat meaning."
    p.moves.any{it !in 0..(if(targetGeneration==1)165 else 251)}->"At least one move did not exist in Generation $targetGeneration."
    p.moves.indices.any{i->p.moves[i]==0&&p.movePP[i]!=0}->"An empty move slot contains PP data that Generation $targetGeneration cannot preserve."
    p.moves.indices.any{i->p.moves[i]!=0&&p.movePP[i] !in 0..63}->"A move has invalid current PP."
    p.language!=2->"Only English source text has a verified mapping to the native Generation $targetGeneration character table."
    p.nickname.length>10||p.nickname.any{encodeGen1Char(it)==null}->"The nickname cannot be represented in native Generation $targetGeneration text."
    p.otName.length>10||p.otName.any{encodeGen1Char(it)==null}->"The Original Trainer name cannot be represented in native Generation $targetGeneration text."
    p.evs.size<6||p.evs.any{it !in 0..255}->"The EV data is outside the Generation 7 per-stat range."
    p.ivs.size<6||p.ivs.any{it !in 0..31}->"The IV data is invalid."
    p.experience !in 0..0xFFFFFFL->"Experience is outside the Generation $targetGeneration record range."
    else->null
}
