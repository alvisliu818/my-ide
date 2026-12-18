package local.autoclaw.core

actual fun currentTimeMillis(): Double = js("Date.now()") as Double
