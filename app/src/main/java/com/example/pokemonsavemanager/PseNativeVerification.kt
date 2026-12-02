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
