package com.example.cometalert.scanner.protocol

enum class SdsModel { SDS100,SDS150,SDS200,UNKNOWN }
enum class SdsCapability { USB_CONTROL,UDP_CONTROL,BATTERY_GSI,CHARGE_STATUS_GCS,NETWORK_AUDIO,WATERFALL }
data class SdsModelCapabilities(val model:SdsModel,val volumeRange:IntRange?,val squelchRange:IntRange?,val capabilities:Set<SdsCapability>) {
    fun require(capability:SdsCapability){check(capability in capabilities){"$capability is not supported by $model."}}
    fun supportsWaterfall(firmware:String?):Boolean {
        if(SdsCapability.WATERFALL !in capabilities || firmware.isNullOrBlank()) return false
        val match=Regex("^(\\d+)\\.(\\d+)").find(firmware.trim()) ?: return false
        val major=match.groupValues[1].toIntOrNull() ?: return false
        val minor=match.groupValues[2].toIntOrNull() ?: return false
        return major>2 || (major==2 && minor>=0)
    }
    fun requireWaterfall(firmware:String?){check(supportsWaterfall(firmware)){"Waterfall requires a supported SDS model with firmware 2.00 or newer."}}
    companion object {
        fun normalize(reported:String)=when(reported.uppercase().replace("-","").replace(" ","")){
            "SDS100","SDS100A"->SdsModel.SDS100
            "SDS150","SDS150GBT"->SdsModel.SDS150
            "SDS200"->SdsModel.SDS200
            else->SdsModel.UNKNOWN
        }
        fun forModel(model:SdsModel)=when(model){
            SdsModel.SDS100->SdsModelCapabilities(model,0..15,0..15,setOf(SdsCapability.USB_CONTROL,SdsCapability.BATTERY_GSI,SdsCapability.WATERFALL))
            SdsModel.SDS150->SdsModelCapabilities(model,0..15,0..15,setOf(SdsCapability.USB_CONTROL,SdsCapability.CHARGE_STATUS_GCS,SdsCapability.WATERFALL))
            SdsModel.SDS200->SdsModelCapabilities(model,0..29,0..19,setOf(SdsCapability.USB_CONTROL,SdsCapability.UDP_CONTROL,SdsCapability.NETWORK_AUDIO,SdsCapability.WATERFALL))
            SdsModel.UNKNOWN->SdsModelCapabilities(model,null,null,emptySet())
        }
    }
}
