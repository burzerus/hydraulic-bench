package com.example.sensordesktop

interface Platform {
    val name: String
}

expect fun getPlatform(): Platform