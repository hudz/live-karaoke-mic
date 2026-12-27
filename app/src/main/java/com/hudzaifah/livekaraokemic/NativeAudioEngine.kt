package com.hudzaifah.livekaraokemic

object NativeAudioEngine {
    init {
        System.loadLibrary("livekaraoke")
    }

    external fun initialize()
    external fun start(): Boolean
    external fun stop()
    external fun setGain(gain: Float)
}
