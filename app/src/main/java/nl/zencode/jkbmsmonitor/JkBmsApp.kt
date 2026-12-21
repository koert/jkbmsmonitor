package nl.zencode.jkbmsmonitor

import android.app.Application
import android.content.Context
import nl.zencode.jkbmsmonitor.bms.BmsManager

/** Owns the BMS client, so its state and connections survive the activity being recreated (rotation). */
class JkBmsApp : Application() {
    lateinit var bms: BmsManager
        private set

    override fun onCreate() {
        super.onCreate()
        bms = BmsManager(this)
        bms.start()
    }
}

val Context.bms: BmsManager get() = (applicationContext as JkBmsApp).bms
