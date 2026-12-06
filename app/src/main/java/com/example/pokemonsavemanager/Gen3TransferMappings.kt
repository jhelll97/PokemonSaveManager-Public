package com.example.pokemonsavemanager

import android.app.Activity
import android.app.AlertDialog

internal data class Gen3ToGen7TransferMeta(
    val speciesName:String,
    val baseFriendship:Int,
    val genderRate:Int,
    val abilityId:Int,
    val baseFriendshipLegalised:Boolean=false
)

internal val pseGen3Orders = arrayOf(
    "GAEM","GAME","GEAM","GEMA","GMAE","GMEA",
    "AGEM","AGME","AEGM","AEMG","AMGE","AMEG",
    "EGAM","EGMA","EAGM","EAMG","EMGA","EMAG",
    "MGAE","MGEA","MAGE","MAEG","MEGA","MEAG"
)

internal fun gen3ForwardReviewedBallMatches(
    originalBall:Int,
    reviewedBall:Int,
    sourceBinding:PseBankSourceBinding?
):Boolean=originalBall==reviewedBall||
    ((sourceBinding?.reviewTag()?:0)and 4)!=0&&originalBall==0&&reviewedBall==4

internal fun gen3ForwardReviewedPidMatches(
    originalPid:Long,
    reviewedPid:Long,
    abilityNumber:Int,
    sourceBinding:PseBankSourceBinding?
):Boolean{
    val needsLegalise=((originalPid.toInt()and 1)+1)!=abilityNumber
    val accepted=((sourceBinding?.reviewTag()?:0)and 1)!=0
    return needsLegalise==accepted&&(!needsLegalise||
        (reviewedPid!=originalPid&&((reviewedPid.toInt()and 1)+1)==abilityNumber))
}

internal fun gen3ToGen7ReviewedPidMatches(
    source:MainActivity.PokemonEntry,
    reviewedPid:Long
):Boolean{
    val originalPid=source.pid and 0xFFFFFFFFL
    fun gen7Shiny(pid:Long):Boolean=(source.tid xor source.sid xor
        (pid.toInt() and 0xFFFF) xor ((pid.toInt() ushr 16) and 0xFFFF))<16
    val expectedPid=if(!source.shiny&&gen7Shiny(originalPid))
        originalPid xor 0x10000000L else originalPid
    return reviewedPid==expectedPid&&gen7Shiny(reviewedPid)==source.shiny
}

internal fun gen3ForwardReviewedAbilityMatches(
    original:MainActivity.PokemonEntry,
    reviewed:MainActivity.PokemonEntry,
    expectedAbility:Int,
    sourceBinding:PseBankSourceBinding
):Boolean{
    val destinationSlot=canonicalGen3DestinationAbilitySlot(original.species,original.abilityNumber)
        ?:return false
    val legalise=destinationSlot!=original.abilityNumber
    return (((sourceBinding.reviewTag()and 2)!=0)==legalise)&&
        canonicalGen3AbilityId(original.species,original.abilityNumber)==expectedAbility&&
        reviewed.ability==expectedAbility&&reviewed.abilityNumber==destinationSlot
}

// PokeAPI pokemon_species.csv gender_rate for National species 1..386.
// Values are the number of eighths female; -1 denotes a genderless species.
private val gen3GenderRates = "1,1,1,1,1,1,1,1,1,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,8,8,8,0,0,0,6,6,6,6,6,6,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,2,2,4,4,4,2,2,2,2,2,2,4,4,4,4,4,4,4,4,4,4,4,4,-1,-1,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,-1,-1,4,4,4,4,0,0,4,4,4,4,4,8,4,8,4,4,4,4,-1,-1,4,4,8,2,2,4,0,4,4,4,-1,1,1,1,1,-1,1,1,1,1,1,1,-1,-1,-1,4,4,4,-1,-1,1,1,1,1,1,1,1,1,1,4,4,4,4,4,4,4,4,4,4,4,4,6,6,1,1,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,1,1,4,4,4,-1,4,4,4,4,4,4,4,6,6,4,4,4,4,4,4,4,4,4,4,4,6,4,4,4,4,4,4,4,4,4,4,-1,4,4,0,0,8,2,2,8,8,-1,-1,-1,4,4,4,-1,-1,-1,1,1,1,1,1,1,1,1,1,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,-1,4,4,4,2,2,6,4,6,6,4,4,4,4,4,4,4,4,4,4,4,0,8,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,-1,-1,4,4,4,4,-1,-1,1,1,1,1,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,4,1,6,4,4,4,-1,-1,-1,-1,-1,-1,8,0,-1,-1,-1,-1,-1".split(',').map { it.toInt() }.toIntArray()

internal fun canonicalGen3GenderRate(species:Int):Int? =
    gen3GenderRates.getOrNull(species-1)

internal fun gen3TransferGender(p:MainActivity.PokemonEntry,genderRate:Int):Int{
    if(genderRate<0)return 2
    if(genderRate<=0)return 0
    if(genderRate>=8)return 1
    // Generation 3 stores the common mixed-gender cutoffs as 31, 63, 127
    // and 191. PokeAPI exposes those ratios as eighths, so rate * 32 is one
    // byte too high at each boundary PID. Keep the native 87.5% cutoff too.
    val threshold=when(genderRate){7->225;else->(genderRate*32-1).coerceIn(1,254)}
    return if(((p.pid and 0xFF).toInt())<threshold)1 else 0
}

internal fun gen3CompatibleOriginTitle(id:Int):String?=when(id){
    1->"Pokémon Sapphire"
    2->"Pokémon Ruby"
    3->"Pokémon Emerald"
    4->"Pokémon FireRed"
    5->"Pokémon LeafGreen"
    15->"Pokémon Colosseum / XD"
    else->null
}

internal fun bindGen3ToGen4ReviewedBallSource(
    fresh:MainActivity.PokemonEntry,
    original:MainActivity.PokemonEntry,
    reviewed:MainActivity.PokemonEntry,
    sourceBinding:PseBankSourceBinding,
    freshFatefulEncounter:Boolean?
):MainActivity.PokemonEntry{
    require(fresh.checksumValid&&fresh.pid==original.pid&&fresh.species==original.species&&
        fresh.tid==original.tid&&fresh.sid==original.sid&&fresh.ball==original.ball){
        "The selected Gen 3 Pokémon changed after review."
    }
    require(freshFatefulEncounter==reviewed.fatefulEncounter){
        "The selected Gen 3 event marker changed after review."
    }
    val ball=if((sourceBinding.reviewTag()and 4)!=0){
        require(original.ball==0&&reviewed.ball==4){
            "The explicit Gen 3 ball Legalise choice no longer matches the reviewed conversion."
        }
        4
    }else{
        require(reviewed.ball==fresh.ball){
            "The reviewed Gen 3 ball no longer matches the exact PK3 source."
        }
        fresh.ball
    }
    val ability=canonicalGen3AbilityId(fresh.species,fresh.abilityNumber)
        ?:error("The exact PK3 species and saved ability slot no longer have a canonical Generation 3 ability.")
    val destinationSlot=canonicalGen3DestinationAbilitySlot(fresh.species,fresh.abilityNumber)
        ?:error("The exact PK3 species no longer has a reviewed canonical destination ability slot.")
    val abilityLegalised=destinationSlot!=fresh.abilityNumber
    require(((sourceBinding.reviewTag()and 2)!=0)==abilityLegalised&&
        reviewed.ability==ability&&reviewed.abilityNumber==destinationSlot){
        "The explicit Gen 3 ability-slot Legalise choice no longer matches the reviewed conversion."
    }
    return fresh.copy(
        ball=ball,ability=ability,abilityNumber=destinationSlot,
        fatefulEncounter=reviewed.fatefulEncounter
    )
}

internal fun gen4EncodeChar(c:Char):Int? = when(c){
    in '0'..'9' -> 0x121 + (c.code-'0'.code)
    in 'A'..'Z' -> 0x12B + (c.code-'A'.code)
    in 'a'..'z' -> 0x145 + (c.code-'a'.code)
    ' ' -> 0x1DE
    '!' -> 0x1AC; '?' -> 0x1AD; ',' -> 0x1AE; '.' -> 0x1AF
    '/' -> 0x1B1; '\'' -> 0x1B3; '(' -> 0x1BA; ')' -> 0x1BB; '♂' -> 0x1BD; '♀' -> 0x1BE
    '+' -> 0x1BF; '-' -> 0x1C0; '*' -> 0x1C1; '=' -> 0x1C3; '&' -> 0x1C4; ':' -> 0x1C6; ';' -> 0x1C7; '@' -> 0x1D0; '%' -> 0x1D2; '_' -> 0x1E9
    else -> null
}

internal fun gen3ToGen4PreflightRejection(
    p:MainActivity.PokemonEntry,allowPidLegalise:Boolean=false
):String?=when{
    !p.checksumValid->"The source PK3 checksum is invalid."
    p.species !in 1..386->"Species #${p.species} is not a valid Generation 3 species."
    p.species==386->"Deoxys form is title-dependent in Generation 3 and is not encoded explicitly in this PK3. PSE will not guess a Gen 4 form."
    p.isEgg->"Generation 3 Egg state is blocked until PSE can prove a destination-valid native PK4 Egg conversion."
    p.heldItem!=0->"Held item #${p.heldItem} is present. Generation 3 and Generation 4 item IDs are not interchangeable, so PSE will not silently remove or remap it."
    p.language!=2->"This PK3 uses language ID ${p.language}. The current Gen 3 text reader can verify English records only, so nickname and OT text cannot be converted safely."
    p.moves.any{it !in 0..354}->"The PK3 contains a move outside the Generation 3 move catalogue."
    p.movePP.any{it !in 0..64}->"A source move PP value is outside the native Generation 3 range."
    p.evs.any{it !in 0..255}||p.evs.sum()>510->"The PK3 EV data is not destination-valid for Generation 4."
    p.ivs.any{it !in 0..31}->"The PK3 IV data is invalid."
    p.ball !in 1..12->"Ball ID ${p.ball} is outside the verified Generation 3 range 1–12; the Bank record and destination were left unchanged."
    gen3CompatibleOriginTitle(p.originGame)==null->"Origin game ID ${p.originGame} is not a documented native Generation 3 title."
    p.abilityNumber !in 1..2->"The PK3 ability slot is invalid."
    allowPidLegalise&&gen3ToGen4PidLegaliseRejection(p.species,p.pid.toInt(),p.abilityNumber)!=null->gen3ToGen4PidLegaliseRejection(p.species,p.pid.toInt(),p.abilityNumber)
    !allowPidLegalise&&((p.pid.toInt() and 1)+1)!=p.abilityNumber->"The PK3 ability flag does not match its PID ability parity. Choose explicit PID Legalise to preserve the recorded ability slot."
    p.nickname.any{gen4EncodeChar(it)==null}->"The nickname contains a character that the native Gen 4 writer cannot represent."
    p.otName.any{gen4EncodeChar(it)==null}->"The Original Trainer name contains a character that the native Gen 4 writer cannot represent."
    else->null
}

internal fun gen3ToGen7PreflightRejection(p:MainActivity.PokemonEntry):String?=when{
    !p.checksumValid->"The source PK3 checksum is invalid."
    p.species !in 1..386->"Species #${p.species} is outside the Generation 3 catalogue."
    p.species==386->"Deoxys form is title-dependent in Generation 3, so PSE will not guess a native Gen 7 form."
    p.form!=0->"Form ${p.form} has no verified direct Gen 3 to Gen 7 mapping."
    p.isEgg->"Eggs do not have a verified Gen 3 to Gen 7 PSE conversion."
    p.heldItem!=0->"Held item #${p.heldItem} cannot be mapped safely because Generation 3 and Generation 7 item IDs are not interchangeable."
    canonicalGen3AbilityId(p.species,p.abilityNumber)==null->"The source ability slot has no canonical Generation 3 ability mapping."
    p.abilityNumber !in 1..2->"The source ability slot is not representable by this route."
    p.nature !in 0..24->"The source nature is invalid."
    p.moves.any{it !in 0..354}->"A source move is outside the Generation 3 move catalogue."
    p.movePP.any{it !in 0..64}->"A source move PP value is outside the native Generation 3 range."
    p.moves.indices.any{p.moves[it]==0&&p.movePP[it]!=0}->"An empty move slot contains PP data that cannot be preserved."
    p.ivs.any{it !in 0..31}->"The source IV data is invalid."
    p.evs.any{it !in 0..255}||p.evs.sum()>510->"The source EV data exceeds destination limits."
    p.markingValue !in 0..0x0F->"The source Generation 3 marking value cannot be represented safely."
    p.ball !in 1..12->"Ball ID ${p.ball} has no verified direct Gen 3 to Gen 7 mapping."
    gen3CompatibleOriginTitle(p.originGame)==null->"Origin game ID ${p.originGame} is not a documented native Generation 3 title."
    p.language !in setOf(1,2,3,4,5,7)->"Language ID ${p.language} is not a native Generation 3 language value."
    p.nickname.isBlank()||p.nickname.any{it=='\uFFFD'||it.code<0x20}->"The nickname cannot be represented exactly by the native PK7 writer."
    p.otName.isBlank()||p.otName.any{it=='\uFFFD'||it.code<0x20}->"The Original Trainer name cannot be represented exactly by the native PK7 writer."
    p.metLevel !in 0..100->"The source met level is outside the native Generation 3 range."
    else->null
}

internal fun gen3ToGen4PidLegaliseRejection(species:Int,pid:Int,abilityNumber:Int):String?{
    if(((pid and 1)+1)==abilityNumber)return null
    return when(species){
        201->"PID Legalise is blocked for Unown because the current conversion cannot prove that a replacement PID preserves its form."
        265->"PID Legalise is blocked for Wurmple because the current conversion cannot prove that a replacement PID preserves its evolution path."
        327->"PID Legalise is blocked for Spinda because changing the PID changes its spot pattern."
        else->null
    }
}

internal fun gen3FindPidPreservingNatureGenderShinyAndAbilitySlot(
    tid:Int,sid:Int,nature:Int,abilityNumber:Int,shiny:Boolean,lowByteMatchesGender:(Int)->Boolean
):Long?{
    if(tid !in 0..0xFFFF||sid !in 0..0xFFFF||nature !in 0..24||abilityNumber !in 1..2)return null
    val parity=abilityNumber-1
    if(shiny){
        for(low in 0..0xFFFF){
            if((low and 1)!=parity||!lowByteMatchesGender(low and 0xFF))continue
            for(shinyValue in 0..7){
                val high=(tid xor sid xor low xor shinyValue) and 0xFFFF
                val pid=(high.toLong() shl 16) or low.toLong()
                if((pid%25L).toInt()==nature)return pid
            }
        }
    }else{
        for(low in 0..0xFFFF){
            if((low and 1)!=parity||!lowByteMatchesGender(low and 0xFF))continue
            // 65536 ≡ 11 (mod 25), and 11⁻¹ ≡ 16 (mod 25). Enumerate
            // every high word that gives the requested nature for this low word.
            val firstHigh=(16*(nature-low)).mod(25)
            var high=firstHigh
            while(high<=0xFFFF){
                val shinyValue=tid xor sid xor low xor high
                if(shinyValue>=8)return (high.toLong() shl 16) or low.toLong()
                high+=25
            }
        }
    }
    return null
}

internal fun gen3ToGen4LegalisedPid(p:MainActivity.PokemonEntry,genderRate:Int):Long{
    require(p.abilityNumber in 1..2){"The PK3 ability slot cannot be preserved."}
    // PK3 stores gender through PID plus the species ratio; the parsed Bank
    // entry intentionally has no standalone gender field. Derive the exact
    // source gender before searching so Legalise never compares candidates
    // against the parser's -1 placeholder.
    val sourceGender=gen3TransferGender(p,genderRate)
    return gen3FindPidPreservingNatureGenderShinyAndAbilitySlot(
        p.tid,p.sid,p.nature,p.abilityNumber,p.shiny
    ){lowByte->gen3TransferGender(p.copy(pid=lowByte.toLong()),genderRate)==sourceGender}
        ?:error("No Generation 3 PID exists that simultaneously preserves nature, gender, shiny state and the saved ability slot.")
}

private val gen3AbilityNames="-------|STENCH|DRIZZLE|SPEED BOOST|BATTLE ARMOR|STURDY|DAMP|LIMBER|SAND VEIL|STATIC|VOLT ABSORB|WATER ABSORB|OBLIVIOUS|CLOUD NINE|COMPOUNDEYES|INSOMNIA|COLOR CHANGE|IMMUNITY|FLASH FIRE|SHIELD DUST|OWN TEMPO|SUCTION CUPS|INTIMIDATE|SHADOW TAG|ROUGH SKIN|WONDER GUARD|LEVITATE|EFFECT SPORE|SYNCHRONIZE|CLEAR BODY|NATURAL CURE|LIGHTNINGROD|SERENE GRACE|SWIFT SWIM|CHLOROPHYLL|ILLUMINATE|TRACE|HUGE POWER|POISON POINT|INNER FOCUS|MAGMA ARMOR|WATER VEIL|MAGNET PULL|SOUNDPROOF|RAIN DISH|SAND STREAM|PRESSURE|THICK FAT|EARLY BIRD|FLAME BODY|RUN AWAY|KEEN EYE|HYPER CUTTER|PICKUP|TRUANT|HUSTLE|CUTE CHARM|PLUS|MINUS|FORECAST|STICKY HOLD|SHED SKIN|GUTS|MARVEL SCALE|LIQUID OOZE|OVERGROW|BLAZE|TORRENT|SWARM|ROCK HEAD|DROUGHT|ARENA TRAP|VITAL SPIRIT|WHITE SMOKE|PURE POWER|SHELL ARMOR|CACOPHONY|AIR LOCK".split("|")
private val gen3SpeciesAbilityRows="65,0|65,0|65,0|66,0|66,0|66,0|67,0|67,0|67,0|19,0|61,0|14,0|19,0|61,0|68,0|51,0|51,0|51,0|50,62|50,62|51,0|51,0|22,61|22,61|9,0|9,0|8,0|8,0|38,0|38,0|38,0|38,0|38,0|38,0|56,0|56,0|18,0|18,0|56,0|56,0|39,0|39,0|34,0|34,0|34,0|27,0|27,0|14,0|19,0|8,71|8,71|53,0|7,0|6,13|6,13|72,0|72,0|22,18|22,18|11,6|11,6|11,6|28,39|28,39|28,39|62,0|62,0|62,0|34,0|34,0|34,0|29,64|29,64|69,5|69,5|69,5|50,18|50,18|12,20|12,20|42,5|42,5|51,39|50,48|50,48|47,0|47,0|1,60|1,60|75,0|75,0|26,0|26,0|26,0|69,5|15,0|15,0|52,75|52,75|43,9|43,9|34,0|34,0|69,31|69,31|7,0|51,0|20,12|26,0|26,0|31,69|31,69|30,32|34,0|48,0|33,0|38,0|33,41|33,41|35,30|35,30|43,0|68,0|12,0|9,0|49,0|52,0|22,0|33,0|22,0|11,75|7,0|50,0|11,0|10,0|18,0|36,0|33,75|33,75|33,4|33,4|69,46|17,47|46,0|46,0|46,0|61,0|61,0|39,0|46,0|28,0|65,0|65,0|65,0|66,0|66,0|66,0|67,0|67,0|67,0|50,51|50,51|15,51|15,51|68,48|68,48|68,15|68,15|39,0|10,35|10,35|9,0|56,0|56,0|55,32|55,32|28,48|28,48|9,0|9,0|9,0|34,0|47,37|47,37|5,69|11,6|34,0|34,0|34,0|50,53|34,0|34,0|3,14|6,11|6,11|28,0|28,0|15,0|12,20|26,0|26,0|23,0|39,48|5,0|5,0|32,50|52,8|69,5|22,50|22,22|38,33|68,0|5,0|68,62|39,51|53,0|62,0|40,49|40,49|12,0|12,0|55,30|55,0|21,0|72,55|33,11|51,5|48,18|48,18|33,0|53,0|5,0|36,0|22,0|20,0|62,0|22,0|12,0|9,0|49,0|47,0|30,32|46,0|46,0|46,0|62,0|61,0|45,0|46,0|46,0|30,0|65,0|65,0|65,0|66,0|66,0|66,0|67,0|67,0|67,0|50,0|22,0|53,0|53,0|19,0|61,0|68,0|61,0|19,0|33,44|33,44|33,44|34,48|34,48|34,48|62,0|62,0|51,0|51,0|28,36|28,36|28,36|33,0|22,0|27,0|27,0|54,0|72,0|54,0|14,0|3,0|25,0|43,0|43,0|43,0|47,62|47,62|47,37|5,42|56,0|56,0|51,0|52,22|5,69|5,69|5,69|74,0|74,0|9,31|9,31|57,0|58,0|35,68|12,0|30,38|64,60|64,60|24,0|24,0|41,12|41,12|12,0|40,0|73,0|47,20|47,20|20,0|52,71|26,26|26,26|8,0|8,0|30,0|30,0|17,0|61,0|26,0|26,0|12,0|12,0|52,75|52,75|26,0|26,0|21,0|21,0|4,0|4,0|33,0|63,0|59,0|16,0|15,0|15,0|26,0|46,0|34,0|26,0|46,0|23,0|39,0|39,0|47,0|47,0|47,0|75,0|33,0|33,0|33,69|33,0|69,0|69,0|22,0|29,0|29,0|29,0|29,0|29,0|29,0|26,0|26,0|2,0|70,0|77,0|32,0|46,0".split("|").map { row ->
    row.split(",").map { it.toInt() }.toIntArray()
}

internal fun canonicalGen3AbilityName(ability:Int):String? =
    gen3AbilityNames.getOrNull(ability)?.takeUnless { ability==0 }
internal fun canonicalGen3SpeciesAbilities(species:Int):IntArray? =
    gen3SpeciesAbilityRows.getOrNull(species-1)?.copyOf()
internal fun canonicalGen3DestinationAbilitySlot(species:Int,slot:Int):Int? {
    if(slot !in 1..2)return null
    val abilities=canonicalGen3SpeciesAbilities(species)?:return null
    return if(abilities.getOrNull(slot-1)?.let{it in 1..77}==true)slot
    else abilities.indexOfFirst{it in 1..77}.takeIf{it>=0}?.plus(1)
}
internal fun canonicalGen3AbilityId(species:Int,slot:Int):Int? {
    val abilities=canonicalGen3SpeciesAbilities(species)?:return null
    val destinationSlot=canonicalGen3DestinationAbilitySlot(species,slot)?:return null
    return abilities.getOrNull(destinationSlot-1)?.takeIf{it in 1..77}
}

internal fun gen2UnownFormFromDvs(dvs:IntArray):Int? {
    if(dvs.size<5||dvs.any{it !in 0..15})return null
    val encoded=((dvs[1] and 6) shl 5) or ((dvs[2] and 6) shl 3) or
        ((dvs[3] and 6) shl 1) or ((dvs[4] and 6) ushr 1)
    return encoded/10
}

internal fun gen2DvsForUnownForm(source:IntArray,form:Int):IntArray? {
    if(source.size<5||source.any{it !in 0..15}||form !in 0..25)return null
    val current=((source[1] and 6) shl 5) or ((source[2] and 6) shl 3) or
        ((source[3] and 6) shl 1) or ((source[4] and 6) ushr 1)
    val end=(form*10+9).coerceAtMost(255)
    val encoded=(form*10..end).minWithOrNull(compareBy<Int>(
        {Integer.bitCount(it xor current)},{kotlin.math.abs(it-current)},{it}
    ))?:return null
    val out=source.copyOf()
    out[1]=(out[1] and 9) or ((encoded ushr 5) and 6)
    out[2]=(out[2] and 9) or ((encoded ushr 3) and 6)
    out[3]=(out[3] and 9) or ((encoded ushr 1) and 6)
    out[4]=(out[4] and 9) or ((encoded shl 1) and 6)
    out[0]=((out[1] and 1) shl 3) or ((out[2] and 1) shl 2) or
        ((out[3] and 1) shl 1) or (out[4] and 1)
    return out.takeIf{gen2UnownFormFromDvs(it)==form}
}

internal fun showPseGen3BallLegaliseDialog(activity:Activity,targetGeneration:Int,onConfirm:()->Unit){
    AlertDialog.Builder(activity)
        .setTitle("Gen 3 → Gen $targetGeneration")
        .setMessage("This PK3 stores ball ID 0, which has no native Generation $targetGeneration ball mapping. PSE can map it to Poké Ball ID 4 only after your explicit choice. This changes destination metadata and does not claim official migration, legality certification or verified provenance. Cancel leaves the Bank record and destination unchanged.")
        .setNegativeButton("Cancel",null)
        .setPositiveButton("Poké Ball"){_,_->onConfirm()}
        .show()
}

internal fun showPseGen3ToGen7FriendshipLegaliseDialog(
    activity:Activity,sourceAbility:Int,sourceFriendship:Int,onConfirm:()->Unit
){
    AlertDialog.Builder(activity)
        .setTitle("Gen 3 → Gen 7 Legalise")
        .setMessage("PSE resolved the exact Generation 3 species name, gender and canonical ability #$sourceAbility, but could not load the destination species base-friendship value.\n\nLegalise can set native PK7 current-handler friendship to the exact source PK3 friendship $sourceFriendship. Original Trainer friendship remains $sourceFriendship in its separate native PK7 field. This changes destination handling metadata and does not claim an official transfer, legality certification or verified provenance.\n\nCancel leaves the Bank record and destination unchanged.")
        .setNegativeButton("Cancel",null)
        .setPositiveButton("Use source friendship"){_,_->onConfirm()}
        .show()
}

internal fun showPseGen3AbilitySlotLegaliseDialog(
    activity:Activity,targetGeneration:Int,sourceSlot:Int,destinationSlot:Int,abilityId:Int,onConfirm:()->Unit
){
    AlertDialog.Builder(activity)
        .setTitle("Gen 3 → Gen $targetGeneration Legalise")
        .setMessage("This PK3 stores ability slot $sourceSlot, but that species has no canonical Generation 3 ability in that slot. Its effective canonical ability is #$abilityId in slot $destinationSlot. PSE can write that same ability to native Gen $targetGeneration slot $destinationSlot only after your explicit choice. This changes destination slot metadata; the source PK3 remains unchanged and this does not claim legality certification or verified provenance. Cancel leaves the Bank record and destination unchanged.")
        .setNegativeButton("Cancel",null)
        .setPositiveButton("Use canonical slot"){_,_->onConfirm()}
        .show()
}

internal fun pseGen3BallReviewLine(sourceBall:Int,destinationBall:Int,targetGeneration:Int):String=
    if(sourceBall==destinationBall)
        "Ball: exact Generation 3 ball ID $sourceBall is preserved in Generation $targetGeneration.\n"
    else
        "Ball Legalise: source PK3 ball ID $sourceBall → Poké Ball ID $destinationBall. This is the explicit destination-metadata change reviewed above; the source PK3 remains unchanged.\n"

internal val gen3MoveNames="-|POUND|KARATE CHOP|DOUBLESLAP|COMET PUNCH|MEGA PUNCH|PAY DAY|FIRE PUNCH|ICE PUNCH|THUNDERPUNCH|SCRATCH|VICEGRIP|GUILLOTINE|RAZOR WIND|SWORDS DANCE|CUT|GUST|WING ATTACK|WHIRLWIND|FLY|BIND|SLAM|VINE WHIP|STOMP|DOUBLE KICK|MEGA KICK|JUMP KICK|ROLLING KICK|SAND-ATTACK|HEADBUTT|HORN ATTACK|FURY ATTACK|HORN DRILL|TACKLE|BODY SLAM|WRAP|TAKE DOWN|THRASH|DOUBLE-EDGE|TAIL WHIP|POISON STING|TWINEEDLE|PIN MISSILE|LEER|BITE|GROWL|ROAR|SING|SUPERSONIC|SONICBOOM|DISABLE|ACID|EMBER|FLAMETHROWER|MIST|WATER GUN|HYDRO PUMP|SURF|ICE BEAM|BLIZZARD|PSYBEAM|BUBBLEBEAM|AURORA BEAM|HYPER BEAM|PECK|DRILL PECK|SUBMISSION|LOW KICK|COUNTER|SEISMIC TOSS|STRENGTH|ABSORB|MEGA DRAIN|LEECH SEED|GROWTH|RAZOR LEAF|SOLARBEAM|POISONPOWDER|STUN SPORE|SLEEP POWDER|PETAL DANCE|STRING SHOT|DRAGON RAGE|FIRE SPIN|THUNDERSHOCK|THUNDERBOLT|THUNDER WAVE|THUNDER|ROCK THROW|EARTHQUAKE|FISSURE|DIG|TOXIC|CONFUSION|PSYCHIC|HYPNOSIS|MEDITATE|AGILITY|QUICK ATTACK|RAGE|TELEPORT|NIGHT SHADE|MIMIC|SCREECH|DOUBLE TEAM|RECOVER|HARDEN|MINIMIZE|SMOKESCREEN|CONFUSE RAY|WITHDRAW|DEFENSE CURL|BARRIER|LIGHT SCREEN|HAZE|REFLECT|FOCUS ENERGY|BIDE|METRONOME|MIRROR MOVE|SELFDESTRUCT|EGG BOMB|LICK|SMOG|SLUDGE|BONE CLUB|FIRE BLAST|WATERFALL|CLAMP|SWIFT|SKULL BASH|SPIKE CANNON|CONSTRICT|AMNESIA|KINESIS|SOFTBOILED|HI JUMP KICK|GLARE|DREAM EATER|POISON GAS|BARRAGE|LEECH LIFE|LOVELY KISS|SKY ATTACK|TRANSFORM|BUBBLE|DIZZY PUNCH|SPORE|FLASH|PSYWAVE|SPLASH|ACID ARMOR|CRABHAMMER|EXPLOSION|FURY SWIPES|BONEMERANG|REST|ROCK SLIDE|HYPER FANG|SHARPEN|CONVERSION|TRI ATTACK|SUPER FANG|SLASH|SUBSTITUTE|STRUGGLE|SKETCH|TRIPLE KICK|THIEF|SPIDER WEB|MIND READER|NIGHTMARE|FLAME WHEEL|SNORE|CURSE|FLAIL|CONVERSION 2|AEROBLAST|COTTON SPORE|REVERSAL|SPITE|POWDER SNOW|PROTECT|MACH PUNCH|SCARY FACE|FAINT ATTACK|SWEET KISS|BELLY DRUM|SLUDGE BOMB|MUD-SLAP|OCTAZOOKA|SPIKES|ZAP CANNON|FORESIGHT|DESTINY BOND|PERISH SONG|ICY WIND|DETECT|BONE RUSH|LOCK-ON|OUTRAGE|SANDSTORM|GIGA DRAIN|ENDURE|CHARM|ROLLOUT|FALSE SWIPE|SWAGGER|MILK DRINK|SPARK|FURY CUTTER|STEEL WING|MEAN LOOK|ATTRACT|SLEEP TALK|HEAL BELL|RETURN|PRESENT|FRUSTRATION|SAFEGUARD|PAIN SPLIT|SACRED FIRE|MAGNITUDE|DYNAMICPUNCH|MEGAHORN|DRAGONBREATH|BATON PASS|ENCORE|PURSUIT|RAPID SPIN|SWEET SCENT|IRON TAIL|METAL CLAW|VITAL THROW|MORNING SUN|SYNTHESIS|MOONLIGHT|HIDDEN POWER|CROSS CHOP|TWISTER|RAIN DANCE|SUNNY DAY|CRUNCH|MIRROR COAT|PSYCH UP|EXTREMESPEED|ANCIENTPOWER|SHADOW BALL|FUTURE SIGHT|ROCK SMASH|WHIRLPOOL|BEAT UP|FAKE OUT|UPROAR|STOCKPILE|SPIT UP|SWALLOW|HEAT WAVE|HAIL|TORMENT|FLATTER|WILL-O-WISP|MEMENTO|FACADE|FOCUS PUNCH|SMELLINGSALT|FOLLOW ME|NATURE POWER|CHARGE|TAUNT|HELPING HAND|TRICK|ROLE PLAY|WISH|ASSIST|INGRAIN|SUPERPOWER|MAGIC COAT|RECYCLE|REVENGE|BRICK BREAK|YAWN|KNOCK OFF|ENDEAVOR|ERUPTION|SKILL SWAP|IMPRISON|REFRESH|GRUDGE|SNATCH|SECRET POWER|DIVE|ARM THRUST|CAMOUFLAGE|TAIL GLOW|LUSTER PURGE|MIST BALL|FEATHERDANCE|TEETER DANCE|BLAZE KICK|MUD SPORT|ICE BALL|NEEDLE ARM|SLACK OFF|HYPER VOICE|POISON FANG|CRUSH CLAW|BLAST BURN|HYDRO CANNON|METEOR MASH|ASTONISH|WEATHER BALL|AROMATHERAPY|FAKE TEARS|AIR CUTTER|OVERHEAT|ODOR SLEUTH|ROCK TOMB|SILVER WIND|METAL SOUND|GRASSWHISTLE|TICKLE|COSMIC POWER|WATER SPOUT|SIGNAL BEAM|SHADOW PUNCH|EXTRASENSORY|SKY UPPERCUT|SAND TOMB|SHEER COLD|MUDDY WATER|BULLET SEED|AERIAL ACE|ICICLE SPEAR|IRON DEFENSE|BLOCK|HOWL|DRAGON CLAW|FRENZY PLANT|BULK UP|BOUNCE|MUD SHOT|POISON TAIL|COVET|VOLT TACKLE|MAGICAL LEAF|WATER SPORT|CALM MIND|LEAF BLADE|DRAGON DANCE|ROCK BLAST|SHOCK WAVE|WATER PULSE|DOOM DESIRE|PSYCHO BOOST".split("|")

internal val gen3MovePp="0,35,25,10,15,20,20,15,15,15,35,30,5,10,30,30,35,35,20,15,20,20,10,20,30,5,25,15,15,15,25,20,5,35,15,20,20,20,15,30,35,20,20,30,25,40,20,15,20,20,20,30,25,15,30,25,5,15,10,5,20,20,20,5,35,20,25,20,20,20,15,20,10,10,40,25,10,35,30,15,20,40,10,15,30,15,20,10,15,10,5,10,10,25,10,20,40,30,30,20,20,15,10,40,15,20,30,20,20,10,40,40,30,30,30,20,30,10,10,20,5,10,30,20,20,20,5,15,10,20,15,15,35,20,15,10,20,30,15,40,20,15,10,5,10,30,10,15,20,15,40,40,10,5,15,10,10,10,15,30,30,10,10,20,10,1,1,10,10,10,5,15,25,15,10,15,30,5,40,15,10,25,10,30,10,20,10,10,10,10,10,20,5,40,5,5,15,5,10,5,15,10,5,10,20,20,40,15,10,20,20,25,5,15,10,5,20,15,20,25,20,5,30,5,10,20,40,5,20,40,20,15,35,10,5,5,5,15,5,20,5,5,15,20,10,5,5,15,15,15,15,10,10,10,10,10,10,10,10,15,15,15,10,20,20,10,20,20,20,20,20,10,10,10,20,20,5,15,10,10,15,10,20,5,5,10,10,20,5,10,20,10,20,20,20,5,5,15,20,10,15,20,15,10,10,15,10,5,5,10,15,10,5,20,25,5,40,10,5,40,15,20,20,5,15,20,30,15,15,5,10,30,20,30,15,5,40,15,5,20,5,15,25,40,15,20,15,20,15,20,10,20,20,5,5".split(",").map { it.toInt() }

internal val gen3ItemNames="-|MASTER BALL|ULTRA BALL|GREAT BALL|POKé BALL|SAFARI BALL|NET BALL|DIVE BALL|NEST BALL|REPEAT BALL|TIMER BALL|LUXURY BALL|PREMIER BALL|POTION|ANTIDOTE|BURN HEAL|ICE HEAL|AWAKENING|PARLYZ HEAL|FULL RESTORE|MAX POTION|HYPER POTION|SUPER POTION|FULL HEAL|REVIVE|MAX REVIVE|FRESH WATER|SODA POP|LEMONADE|MOOMOO MILK|ENERGYPOWDER|ENERGY ROOT|HEAL POWDER|REVIVAL HERB|ETHER|MAX ETHER|ELIXIR|MAX ELIXIR|LAVA COOKIE|BLUE FLUTE|YELLOW FLUTE|RED FLUTE|BLACK FLUTE|WHITE FLUTE|BERRY JUICE|SACRED ASH|SHOAL SALT|SHOAL SHELL|RED SHARD|BLUE SHARD|YELLOW SHARD|GREEN SHARD|UNUSED #52|UNUSED #53|UNUSED #54|UNUSED #55|UNUSED #56|UNUSED #57|UNUSED #58|UNUSED #59|UNUSED #60|UNUSED #61|UNUSED #62|HP UP|PROTEIN|IRON|CARBOS|CALCIUM|RARE CANDY|PP UP|ZINC|PP MAX|UNUSED #72|GUARD SPEC.|DIRE HIT|X ATTACK|X DEFEND|X SPEED|X ACCURACY|X SPECIAL|POKé DOLL|FLUFFY TAIL|UNUSED #82|SUPER REPEL|MAX REPEL|ESCAPE ROPE|REPEL|UNUSED #87|UNUSED #88|UNUSED #89|UNUSED #90|UNUSED #91|UNUSED #92|SUN STONE|MOON STONE|FIRE STONE|THUNDERSTONE|WATER STONE|LEAF STONE|UNUSED #99|UNUSED #100|UNUSED #101|UNUSED #102|TINYMUSHROOM|BIG MUSHROOM|UNUSED #105|PEARL|BIG PEARL|STARDUST|STAR PIECE|NUGGET|HEART SCALE|UNUSED #112|UNUSED #113|UNUSED #114|UNUSED #115|UNUSED #116|UNUSED #117|UNUSED #118|UNUSED #119|UNUSED #120|ORANGE MAIL|HARBOR MAIL|GLITTER MAIL|MECH MAIL|WOOD MAIL|WAVE MAIL|BEAD MAIL|SHADOW MAIL|TROPIC MAIL|DREAM MAIL|FAB MAIL|RETRO MAIL|CHERI BERRY|CHESTO BERRY|PECHA BERRY|RAWST BERRY|ASPEAR BERRY|LEPPA BERRY|ORAN BERRY|PERSIM BERRY|LUM BERRY|SITRUS BERRY|FIGY BERRY|WIKI BERRY|MAGO BERRY|AGUAV BERRY|IAPAPA BERRY|RAZZ BERRY|BLUK BERRY|NANAB BERRY|WEPEAR BERRY|PINAP BERRY|POMEG BERRY|KELPSY BERRY|QUALOT BERRY|HONDEW BERRY|GREPA BERRY|TAMATO BERRY|CORNN BERRY|MAGOST BERRY|RABUTA BERRY|NOMEL BERRY|SPELON BERRY|PAMTRE BERRY|WATMEL BERRY|DURIN BERRY|BELUE BERRY|LIECHI BERRY|GANLON BERRY|SALAC BERRY|PETAYA BERRY|APICOT BERRY|LANSAT BERRY|STARF BERRY|ENIGMA BERRY|UNUSED #176|UNUSED #177|UNUSED #178|BRIGHTPOWDER|WHITE HERB|MACHO BRACE|EXP. SHARE|QUICK CLAW|SOOTHE BELL|MENTAL HERB|CHOICE BAND|KING'S ROCK|SILVERPOWDER|AMULET COIN|CLEANSE TAG|SOUL DEW|DEEPSEATOOTH|DEEPSEASCALE|SMOKE BALL|EVERSTONE|FOCUS BAND|LUCKY EGG|SCOPE LENS|METAL COAT|LEFTOVERS|DRAGON SCALE|LIGHT BALL|SOFT SAND|HARD STONE|MIRACLE SEED|BLACKGLASSES|BLACK BELT|MAGNET|MYSTIC WATER|SHARP BEAK|POISON BARB|NEVERMELTICE|SPELL TAG|TWISTEDSPOON|CHARCOAL|DRAGON FANG|SILK SCARF|UP-GRADE|SHELL BELL|SEA INCENSE|LAX INCENSE|LUCKY PUNCH|METAL POWDER|THICK CLUB|STICK|UNUSED #226|UNUSED #227|UNUSED #228|UNUSED #229|UNUSED #230|UNUSED #231|UNUSED #232|UNUSED #233|UNUSED #234|UNUSED #235|UNUSED #236|UNUSED #237|UNUSED #238|UNUSED #239|UNUSED #240|UNUSED #241|UNUSED #242|UNUSED #243|UNUSED #244|UNUSED #245|UNUSED #246|UNUSED #247|UNUSED #248|UNUSED #249|UNUSED #250|UNUSED #251|UNUSED #252|UNUSED #253|RED SCARF|BLUE SCARF|PINK SCARF|GREEN SCARF|YELLOW SCARF|MACH BIKE|COIN CASE|ITEMFINDER|OLD ROD|GOOD ROD|SUPER ROD|S.S. TICKET|CONTEST PASS|UNUSED #267|WAILMER PAIL|DEVON GOODS|SOOT SACK|BASEMENT KEY|ACRO BIKE|{POKEBLOCK} CASE|LETTER|EON TICKET|RED ORB|BLUE ORB|SCANNER|GO-GOGGLES|METEORITE|RM. 1 KEY|RM. 2 KEY|RM. 4 KEY|RM. 6 KEY|STORAGE KEY|ROOT FOSSIL|CLAW FOSSIL|DEVON SCOPE|TM01|TM02|TM03|TM04|TM05|TM06|TM07|TM08|TM09|TM10|TM11|TM12|TM13|TM14|TM15|TM16|TM17|TM18|TM19|TM20|TM21|TM22|TM23|TM24|TM25|TM26|TM27|TM28|TM29|TM30|TM31|TM32|TM33|TM34|TM35|TM36|TM37|TM38|TM39|TM40|TM41|TM42|TM43|TM44|TM45|TM46|TM47|TM48|TM49|TM50|HM01|HM02|HM03|HM04|HM05|HM06|HM07|HM08|UNUSED #347|UNUSED #348|OAK'S PARCEL|POKé FLUTE|SECRET KEY|BIKE VOUCHER|GOLD TEETH|OLD AMBER|CARD KEY|LIFT KEY|HELIX FOSSIL|DOME FOSSIL|SILPH SCOPE|BICYCLE|TOWN MAP|VS SEEKER|FAME CHECKER|TM CASE|BERRY POUCH|TEACHY TV|TRI-PASS|RAINBOW PASS|TEA|MYSTICTICKET|AURORATICKET|POWDER JAR|RUBY|SAPPHIRE|MAGMA EMBLEM|OLD SEA MAP".split("|")

internal fun canonicalGen3ItemName(itemId:Int):String? =
    gen3ItemNames.getOrNull(itemId)?.let { if(itemId==0)"None" else it }

internal fun canonicalGen3MoveName(moveId:Int):String? =
    gen3MoveNames.getOrNull(moveId)?.let { if(moveId==0)"None" else it }

internal fun canonicalGen3MovePp(moveId:Int):Int? = gen3MovePp.getOrNull(moveId)
