package com.example.pokemonsavemanager

import android.app.AlertDialog
import android.net.Uri
import java.io.File

internal fun MainActivity.prepareGen3ToGen5TransferImpl(
    bankFile:File,shown:MainActivity.PokemonEntry,legalisePid:Boolean,legaliseBall:Boolean,
    destinationFile:File,openedUri:Uri?,openedLabel:String?,bound:()->Boolean,bankRoot:()->File?,
    restart:(MainActivity.PokemonEntry,Boolean,Boolean)->Unit
){
    if(!bound())return showDialog("Gen 3 → Gen 5","The destination identity changed. Reopen PSE Bank.")
    val root=bankRoot()?:return showDialog("Gen 3 → Gen 5","The PSE Bank path could not be verified.")
    val canonical=runCatching{bankFile.canonicalFile}.getOrNull()
        ?:return showDialog("Gen 3 → Gen 5","The selected Bank path could not be verified.")
    if(canonical.parentFile!=root||!canonical.isFile||!canonical.extension.equals("pk3",true))
        return showDialog("Gen 3 → Gen 5","The selected record is outside the Generation 3 PSE Bank.")
    val sourceBinding=PseBankSourceBinding.capture(canonical)
        ?:return showDialog("Gen 3 → Gen 5","The selected Bank identity could not be captured.")
    val bank=runCatching{canonical.readBytes()}.getOrNull()
        ?:return showDialog("Gen 3 → Gen 5","The selected Bank record could not be read.")
    pseGen3ForwardTextBlocker(bank)?.let{
        return showDialog("Gen 3 → Gen 5 blocked","$it\n\nThe Bank record and destination were left unchanged.")
    }
    val source=(if(bank.size==80)parsePk3(bank,0,false)else null)
        ?:return showDialog("Gen 3 → Gen 5","The selected Bank record is not a valid PK3.")
    if(!source.checksumValid||source.pid!=shown.pid||source.species!=shown.species||
        source.tid!=shown.tid||source.sid!=shown.sid)
        return showDialog("Gen 3 → Gen 5","The selected Bank record changed or failed its checksum. Nothing was changed.")
    if(legaliseBall&&source.ball!=0)
        return showDialog("Gen 3 → Gen 5","The selected PK3 no longer matches the reviewed Pokémon.")
    if(source.ball==0&&!legaliseBall){
        showPseGen3BallLegaliseDialog(this,5){
            if(!sourceBinding.matches(bank,true))showDialog("Gen 3 → Gen 5","The selected Bank identity changed after Legalise review. Nothing was changed.")
            else restart(shown,legalisePid,true)
        }
        return
    }
    val abilityReview=reviewPseGen3ToGen5AbilitySlot(source,shown,sourceBinding,bank){reviewed->
        restart(reviewed,legalisePid,legaliseBall)
    }?:return
    val sourceAbility=abilityReview.abilityId
    val destinationAbilitySlot=abilityReview.destinationSlot
    val abilitySlotLegalised=abilityReview.legalised
    val sourceFateful=gen3FatefulEncounter(bank)
        ?:return showDialog("Gen 3 → Gen 5 blocked","The native Generation 3 event marker could not be read exactly.\n\nThe Bank record and destination were left unchanged.")
    // Bind this route to native PK3 identity: species plus the saved ability
    // slot. PK3 has no stored ability ID, so a stale derived cache cannot
    // reject the conversion or be written as provenance.
    val conversionSource=source.copy(
        ability=sourceAbility,
        abilityNumber=destinationAbilitySlot,
        ball=if(legaliseBall)4 else source.ball,
        fatefulEncounter=sourceFateful
    )
    val needsPidLegalise=((conversionSource.pid.toInt() and 1)+1)!=conversionSource.abilityNumber
    if(needsPidLegalise&&!legalisePid){
        AlertDialog.Builder(this).setTitle("Legalise Gen 3 ability PID")
            .setMessage(pseGen3ToGen5PidLegaliseMessage(abilitySlotLegalised))
            .setNegativeButton("Cancel",null).setPositiveButton("Legalise PID"){_,_->
                if(!sourceBinding.matches(bank,true))showDialog("Gen 3 → Gen 5","The selected Bank identity changed after Legalise review. Nothing was changed.")
                else restart(shown,true,legaliseBall)
            }.show()
        return
    }
    gen3ToGen4PreflightRejection(conversionSource,legalisePid)?.let{
        return showDialog("Gen 3 → Gen 5 blocked","$it\n\nThe Bank record and destination were left unchanged.")
    }
    pseGen3MarkingBlocker(source.markingValue)?.let{
        return showDialog("Gen 3 → Gen 5 blocked",it)
    }
    source.moves.indices.firstOrNull{source.moves[it]==0&&source.movePP[it]!=0}?.let{slot->
        return showDialog("Gen 3 → Gen 5 blocked",
            "Move slot ${slot+1} is empty but carries ${source.movePP[slot]} current PP. Native PK5 cannot preserve PP without a move, so PSE will not clear it silently.\n\nThe Bank record and destination were left unchanged.")
    }
    val sourcePpUps=gen3MovePpUps(bank)
    source.moves.indices.firstOrNull{source.moves[it]==0&&sourcePpUps[it]!=0}?.let{slot->
        return showDialog("Gen 3 → Gen 5 blocked",
            "Move slot ${slot+1} is empty but carries ${sourcePpUps[slot]} PP Up level. Native PK5 cannot preserve PP Ups without a move, so PSE will not clear it silently.\n\nThe Bank record and destination were left unchanged.")
    }
    val destination=runCatching{destinationFile.readBytes()}.getOrNull()
        ?:return showDialog("Gen 3 → Gen 5","The destination save could not be read.")
    val profile=detectGen5Profile(destination)
        ?:return showDialog("Gen 3 → Gen 5","Load a valid Black, White, Black 2 or White 2 save first.")
    if(!gen5ChecksumTableValid(destination,profile)||(0 until 24).any{!gen5BoxChecksumValid(destination,it,profile)})
        return showDialog("Gen 3 → Gen 5","The loaded destination is not a valid, checksum-clean Generation 5 save.")
    fun snapshotsMatch()=bound()&&runCatching{
        destinationFile.readBytes().contentEquals(destination)&&sourceBinding.matches(bank,true)
    }.getOrDefault(false)
    val loading=AlertDialog.Builder(this).setTitle("Prepare Gen 3 → Gen 5")
        .setMessage("Resolving the canonical source ability and preparing a verified native PK5…")
        .setCancelable(false).create();loading.show()
    loadGen3ToGen4MetaAsync(conversionSource,5,3){meta,reason->
        if(loading.isShowing)loading.dismiss()
        if(!snapshotsMatch())return@loadGen3ToGen4MetaAsync showDialog("Gen 3 → Gen 5","The destination or Bank record changed during preparation. Nothing was changed.")
        if(meta==null)return@loadGen3ToGen4MetaAsync showDialog("Gen 3 → Gen 5 blocked",
            (reason?:"Generation 5 conversion metadata could not be verified.")+"\n\nThe Bank record and destination were left unchanged.")
        val plan=try{makeGen3ToGen4Plan(conversionSource,meta,legalisePid)}catch(e:Exception){
            return@loadGen3ToGen4MetaAsync showDialog("Gen 3 → Gen 5 blocked",
                (e.message?:"No safe mapping is available.")+"\n\nThe Bank record and destination were left unchanged.")
        }
        val bridge=try{buildGen3ToGen4Pk4(bank,conversionSource,destination,plan,false,true)}catch(e:Exception){
            return@loadGen3ToGen4MetaAsync showDialog("Gen 3 → Gen 5 blocked",e.message?:"The conversion bridge could not be prepared.")
        }
        val bridgeSource=parsePk4(bridge,false)
            ?:return@loadGen3ToGen4MetaAsync showDialog("Gen 3 → Gen 5","The conversion bridge could not be reopened.")
        val pk5=try{buildGen4ToGen5Pk5(
            bridge,bridgeSource,destination,meta,verifyExactNative=true,nativeGen3Bridge=true,
            resolvedNativeGen3Ability=sourceAbility
        )}catch(e:Exception){
            return@loadGen3ToGen4MetaAsync showDialog("Gen 3 → Gen 5 blocked",(e.message?:"No safe native PK5 mapping is available.")+"\n\nNothing was changed.")
        }
        val converted=parsePk5(pk5,false)
            ?:return@loadGen3ToGen4MetaAsync showDialog("Gen 3 → Gen 5","The prepared PK5 could not be re-read.")
        val prepared=MainActivity.Gen4Gen5Prepared(
            sourceGeneration=3,bankFile=canonical,bankBytes=bank,source=conversionSource,
            destination=destination,meta=meta,pk5=pk5,converted=converted,
            destinationFile=destinationFile,sourceUri=openedUri,sourceLabel=openedLabel,gen3Plan=plan,
            sourceBinding=sourceBinding.withReviewTag(if(abilitySlotLegalised)2 else 0)
        )
        val oldMet=if(source.metLocation==0)"none" else "#${source.metLocation}"
        val pidNotice=pseGen3ToGen5PidNotice(source,converted,abilitySlotLegalised)
        val preview=buildString{
            append("PSE Bank conversion preview\n\n")
            append("Preserved: species, shiny state, gender, nature, OT/TID/SID, nickname, EXP, friendship, IVs, EVs, moves, current PP, PP Ups, Pokérus, markings, Ball, language, source title and fateful-encounter marker (${conversionSource.fatefulEncounter}). The marker is retained as source data, not verified event provenance.\n")
            append("$pidNotice\n")
            append(pseGen3AbilityReviewLine(source,meta.abilityId,5,conversionSource.abilityNumber))
            append(pseGen3BallReviewLine(source.ball,conversionSource.ball,5))
            append(pseGen3ToGen5MarkingReviewLine(source.markingValue))
            append("Required format changes: this route blocks nonzero held items, and empty move slots carrying PP or PP Ups are blocked instead of cleared. Gen 3 met location $oldMet, original met/egg details, contest data and ribbons are not represented by this bounded PK5 conversion. The PK5 uses unspecified met location 0, derived level ${plan.level}, and conversion date 20${plan.metYear.toString().padStart(2,'0')}-${plan.metMonth.toString().padStart(2,'0')}-${plan.metDay.toString().padStart(2,'0')}.\n\n")
            append("This is a PSE conversion, not an in-game trade or a claim of official transfer provenance. The source save stays unchanged. The exact Gen 3 Bank record remains until the reviewed PK5, Pokédex update, checksums and reopened destination verify; failures restore both sides from the verified recovery path.")
        }
        AlertDialog.Builder(this).setTitle("${source.nickname.ifBlank{meta.speciesName}} • Gen 3 → Gen 5")
            .setMessage(preview).setNegativeButton("Cancel",null)
            .setPositiveButton("Choose destination"){_,_->
                if(!snapshotsMatch())showDialog("Gen 3 → Gen 5","The destination or Bank record changed after review. Nothing was changed.")
                else chooseGen4ToGen5Destination(prepared)
            }.show()
    }
}

