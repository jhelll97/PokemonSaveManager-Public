package com.example.pokemonsavemanager

private fun gen3ToGen6ReadU16(data:ByteArray,offset:Int):Int=
    (data[offset].toInt() and 0xFF) or ((data[offset+1].toInt() and 0xFF) shl 8)

private fun gen3ToGen6ReadU32(data:ByteArray,offset:Int):Long=
    (data[offset].toLong() and 0xFF) or
        ((data[offset+1].toLong() and 0xFF) shl 8) or
        ((data[offset+2].toLong() and 0xFF) shl 16) or
        ((data[offset+3].toLong() and 0xFF) shl 24)

private fun gen3ToGen6ReadString(data:ByteArray,offset:Int,byteLength:Int):String {
    val value=StringBuilder()
    var p=offset
    val end=minOf(offset+byteLength,data.size)
    while(p+1<end) {
        val ch=gen3ToGen6ReadU16(data,p)
        if(ch==0||ch==0xFFFF)break
        value.append(if(ch in 0xD800..0xDFFF)'�' else ch.toChar())
        p+=2
    }
    return value.toString().trimEnd('\u0000')
}

private fun gen3ToGen6ExactStringField(
    data:ByteArray,offset:Int,byteLength:Int,value:String
):Boolean {
    if(offset<0||byteLength<2||offset+byteLength>data.size||value.length>byteLength/2-1)return false
    for(i in 0 until byteLength/2) {
        val expected=if(i<value.length)value[i].code else 0
        if(gen3ToGen6ReadU16(data,offset+i*2)!=expected)return false
    }
    return true
}

internal fun gen3ToGen6Pk6NativeMismatch(
    encrypted:ByteArray,
    actual:MainActivity.PokemonEntry,
    source:MainActivity.PokemonEntry,
    expectedPid:Long,
    actualHandlerName:String,
    expectedHandlerName:String,
    expectedHandlerGender:Int,
    expectedMarkingValue:Int,
    actualPpUps:IntArray,
    expectedPpUps:IntArray
):String? {
    val native=decryptPk6Bytes(encrypted,encrypted.size)
    val pid=gen3ToGen6ReadU32(native,0x18)
    val shiny=(source.tid xor source.sid xor (pid.toInt() and 0xFFFF) xor
        ((pid.toInt() ushr 16) and 0xFFFF))<16
    val genderForm=native[0x1D].toInt() and 0xFF
    val ivWord=gen3ToGen6ReadU32(native,0x74)
    val moves=IntArray(4){gen3ToGen6ReadU16(native,0x5A+it*2)}
    val movePp=IntArray(4){native[0x62+it].toInt() and 0xFF}
    val nativePpUps=IntArray(4){native[0x66+it].toInt() and 0xFF}
    val evs=IntArray(6){native[0x1E+it].toInt() and 0xFF}
    val ivs=IntArray(6){((ivWord ushr (it*5)) and 31L).toInt()}
    var expectedEc=(source.pid xor (source.tid.toLong() shl 16) xor
        source.sid.toLong() xor 0x47354736L) and 0xFFFFFFFFL
    if(expectedEc==0L)expectedEc=1L
    var checksum=0
    var checksumOffset=0x08
    while(checksumOffset+1<native.size) {
        checksum=(checksum+gen3ToGen6ReadU16(native,checksumOffset)) and 0xFFFF
        checksumOffset+=2
    }
    return when {
        !actual.checksumValid||gen3ToGen6ReadU16(native,0x06)!=checksum->"checksum"
        gen3ToGen6ReadU32(native,0x00)!=expectedEc->"Encryption Constant"
        gen3ToGen6ReadU16(native,0x04)!=0->"sanity field"
        gen3ToGen6ReadU16(native,0x08)!=source.species->"species"
        pid!=expectedPid->"PID"
        gen3ToGen6ReadU16(native,0x0C)!=source.tid->"Trainer ID"
        gen3ToGen6ReadU16(native,0x0E)!=source.sid->"Secret ID"
        !gen3ToGen6ExactStringField(native,0x40,26,source.nickname)->"nickname"
        ((ivWord ushr 31) and 1L)!=(if(source.isNicknamed)1L else 0L)->"nickname flag"
        !gen3ToGen6ExactStringField(native,0xB0,26,source.otName)->"Original Trainer name"
        gen3ToGen6ReadU32(native,0x10)!=source.experience->"experience"
        (native[0x14].toInt() and 0xFF)!=source.ability->"ability"
        (native[0x15].toInt() and 0xFF)!=source.abilityNumber->"ability slot"
        gen3ToGen6ReadU16(native,0x16)!=0->"marking flags"
        (native[0x1C].toInt() and 0xFF)!=source.nature->"nature"
        ((genderForm ushr 1) and 3)!=source.gender->"gender"
        (genderForm ushr 3)!=source.form->"form"
        shiny!=source.shiny->"shiny state"
        ((genderForm and 1)!=0)!=source.fatefulEncounter->"fateful encounter flag"
        gen3ToGen6ReadU16(native,0x0A)!=0->"held item"
        (native[0xA2].toInt() and 0xFF)!=source.friendship||
            (native[0xCA].toInt() and 0xFF)!=source.friendship->"friendship"
        (0xCB until 0xD1).any{(native[it].toInt() and 0xFF)!=0}->
            "Original Trainer affection and memory"
        (native[0x93].toInt() and 0xFF)!=1->"current handler"
        !gen3ToGen6ExactStringField(native,0x78,26,expectedHandlerName)||
            actualHandlerName!=expectedHandlerName->"current handler name"
        (native[0x92].toInt() and 0xFF)!=expectedHandlerGender->"current handler gender"
        (0x94 until 0xA2).any{(native[it].toInt() and 0xFF)!=0}->"geographic history"
        (0xA3 until 0xB0).any{(native[it].toInt() and 0xFF)!=0}->
            "current handler affection and memory"
        (native[0x2A].toInt() and 0xFF)!=expectedMarkingValue->"markings"
        !moves.contentEquals(source.moves)->"moves"
        !movePp.contentEquals(source.movePP)->"move PP"
        !nativePpUps.contentEquals(expectedPpUps)||
            !actualPpUps.contentEquals(expectedPpUps)->"PP-Up data"
        !evs.contentEquals(source.evs)->"EVs"
        (0 until 6).any{(native[0x24+it].toInt() and 0xFF)!=0}->"contest stats"
        (0x2C until 0x40).any{(native[it].toInt() and 0xFF)!=0}->
            "ribbon and training metadata"
        !ivs.contentEquals(source.ivs)->"IVs"
        (native[0x2B].toInt() and 0xFF)!=
            (((source.pokerusStrain and 0xF) shl 4) or (source.pokerusDays and 0xF))->"Pokérus"
        (0 until 4).any{gen3ToGen6ReadU16(native,0x6A+it*2)!=0}->"relearn moves"
        gen3ToGen6ReadU16(native,0x72)!=0->"Secret Super Training flags"
        ((ivWord ushr 30) and 1L)!=0L->"Egg flag"
        gen3ToGen6ReadU16(native,0xD8)!=0->"Egg location"
        gen3ToGen6ReadU16(native,0xDA)!=30001->"met location"
        (native[0xDC].toInt() and 0xFF)!=source.ball->"Ball"
        (native[0xDD].toInt() and 0x7F)!=source.metLevel->"met level"
        ((native[0xDD].toInt() ushr 7) and 1)!=source.otGender->"Original Trainer gender"
        (native[0xDF].toInt() and 0xFF)!=source.originGame->"origin game"
        (native[0xE3].toInt() and 0xFF)!=source.language->"language"
        (native[0xD1].toInt() and 0xFF)!=source.eggYear->"Egg year"
        (native[0xD2].toInt() and 0xFF)!=source.eggMonth->"Egg month"
        (native[0xD3].toInt() and 0xFF)!=source.eggDay->"Egg day"
        (native[0xD4].toInt() and 0xFF)!=source.metYear->"met year"
        (native[0xD5].toInt() and 0xFF)!=source.metMonth->"met month"
        (native[0xD6].toInt() and 0xFF)!=source.metDay->"met day"
        (native[0xD7].toInt() and 0xFF)!=0->"met-data padding"
        (native[0xE0].toInt() and 0xFF)!=0->"country"
        (native[0xE1].toInt() and 0xFF)!=0->"region"
        (native[0xE2].toInt() and 0xFF)!=0->"console region"
        (native[0xDE].toInt() and 0xFF)!=0->"Hyper Training flags"
        (0xE4 until native.size).any{(native[it].toInt() and 0xFF)!=0}->
            "trailing reserved data"
        else->null
    }
}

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
