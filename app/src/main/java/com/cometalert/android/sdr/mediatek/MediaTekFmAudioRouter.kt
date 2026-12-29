package com.cometalert.android.sdr.mediatek

import android.content.Context
import android.media.AudioManager

/**
 * Optional vendor AudioPolicy route hint for firmware that recognizes the
 * MediaTek FM parameters. This is not a portable Android API and a successful
 * setParameters() call does not prove that the HAL applied the route.
 *
 * Call only while MediaTekFmHardwareSource is actively receiving. Always
 * disable the route when FM reception stops.
 */
class MediaTekFmAudioRouter(context: Context) {
    private val audioManager =
        context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    fun setFmAudioEnabled(enabled: Boolean): Result<Unit> = runCatching {
        val parameters = if (enabled) {
            "AudioFmPreStop=0;FmRxEnable=1"
        } else {
            "AudioFmPreStop=1;FmRxEnable=0"
        }
        audioManager.setParameters(parameters)
    }
}
