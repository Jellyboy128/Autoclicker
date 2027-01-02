package com.example.autoclicker

import android.os.Binder
import android.os.Parcel
import kotlin.system.exitProcess

// Запускается Shizuku в отдельном процессе с правами shell
class TouchService : Binder() {
    private external fun nativeStart(): String
    private external fun nativeFinger(action: Int, id: Int, u: Float, v: Float)
    private external fun nativeStop()
    private external fun nativeHit(zones: FloatArray): Int

    private external fun nativeRecord(on: Boolean): Long
    private external fun nativeRead(): IntArray

    init {
        System.loadLibrary("touchmerge")
    }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        when (code) {
            START -> reply?.writeString(nativeStart())
            FINGER -> nativeFinger(data.readInt(), data.readInt(), data.readFloat(), data.readFloat())
            STOP -> nativeStop()
            HIT -> reply?.writeInt(nativeHit(FloatArray(8) { data.readFloat() }))
            RECORD -> reply?.writeLong(nativeRecord(data.readInt() == 1))
            READ -> reply?.writeIntArray(nativeRead())
            DESTROY -> exitProcess(0)
            else -> return super.onTransact(code, data, reply, flags)
        }
        return true
    }

    companion object {
        const val START = 1
        const val FINGER = 2
        const val STOP = 3
        const val HIT = 4
        const val RECORD = 5
        const val READ = 6
        const val DESTROY = 16777115 // так Shizuku просит службу завершиться
    }
}
