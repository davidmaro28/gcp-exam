package com.example

import android.app.Application
import com.example.data.AceRepository

class AceApplication : Application() {
    val repository: AceRepository by lazy {
        AceRepository(applicationContext)
    }
}
