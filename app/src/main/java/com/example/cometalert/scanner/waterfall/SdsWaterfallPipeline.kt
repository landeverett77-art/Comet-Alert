package com.example.cometalert.scanner.waterfall

import com.example.cometalert.scanner.protocol.SdsCapability
import com.example.cometalert.scanner.protocol.SdsModelCapabilities
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

data class WaterfallStatus(val active:Boolean,val mode:String?,val centerFrequency:String?,val lowerFrequency:String?,val upperFrequency:String?)
data class WaterfallFrame(val bins:IntArray,val receivedAtMs:Long=System.currentTimeMillis())
interface WaterfallCommands {
    suspend fun getStatus():WaterfallStatus
    suspend fun startPublication()
    suspend fun getFrame():IntArray
    suspend fun stopPublication()
}

/** GST mode is verified before PWF/GWF; consumers receive frames through SharedFlow. */
class SdsWaterfallPipeline(private val capabilities:SdsModelCapabilities,private val firmware:String?,private val commands:WaterfallCommands,private val scope:CoroutineScope) {
    private val output=MutableSharedFlow<WaterfallFrame>(extraBufferCapacity=4)
    val frames:SharedFlow<WaterfallFrame> = output.asSharedFlow()
    private var job:Job?=null
    fun start(intervalMs:Long=250L) {
        capabilities.requireWaterfall(firmware)
        require(intervalMs in 100L..5000L)
        check(job==null){"Waterfall already active."}
        job=scope.launch(Dispatchers.IO) {
            val status=commands.getStatus()
            check(status.active){"Scanner is not in Waterfall mode; sweep polling is blocked."}
            commands.startPublication()
            try {
                while(true) {
                    val bins=commands.getFrame()
                    require(bins.size==240){"GWF frame must contain exactly 240 bins."}
                    output.emit(WaterfallFrame(bins))
                    delay(intervalMs)
                }
            } finally { commands.stopPublication() }
        }
    }
    suspend fun stop(){job?.cancelAndJoin();job=null}
}
