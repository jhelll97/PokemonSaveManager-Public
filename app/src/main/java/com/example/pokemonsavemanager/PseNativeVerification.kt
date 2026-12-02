package com.example.pokemonsavemanager

internal fun requireExactPk5Native(
    expectedPlain:ByteArray,
    reopenedPlain:ByteArray?,
    checksumValid:Boolean
){
    val reopened=reopenedPlain?:error("The converted PK5 could not be decrypted.")
    val expected=expectedPlain.copyOf()
    var checksum=0
    for(offset in 0x08 until 0x88 step 2){
        val word=(expected[offset].toInt() and 0xFF) or
            ((expected[offset+1].toInt() and 0xFF) shl 8)
        checksum=(checksum+word) and 0xFFFF
    }
    expected[0x06]=(checksum and 0xFF).toByte()
    expected[0x07]=((checksum ushr 8) and 0xFF).toByte()
    require(checksumValid&&reopened.contentEquals(expected)){
        "The converted PK5 native bytes or checksum changed during encryption and reopen verification."
    }
}

internal fun pk5ConversionMessage(code:Int):String=when(code){
    0->"The preserved Gen 4 Bank record has an unexpected size."
    1->"A valid Generation 5 destination save is required."
    2->"The source ability does not match the verified Generation 5 ability slot."
    3->"The source gender does not match the verified species gender ratio."
    4->"The source PP-Up values could not be read safely."
    5->"The source PK4 could not be decrypted."
    6->"The converted PK5 could not be parsed."
    7->"The converted PK5 did not preserve every supported field."
    else->error("Unknown PK5 conversion message.")
}
