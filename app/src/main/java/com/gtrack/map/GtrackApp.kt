package com.gtrack.map

import android.app.Application
import com.gtrack.map.db.Db

class GtrackApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Db.init(this)
    }
}
