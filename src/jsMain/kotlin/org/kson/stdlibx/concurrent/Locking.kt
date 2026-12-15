package org.kson.stdlibx.concurrent

// JavaScript runs one thread
internal actual fun <T> withLock(lock: Any, block: () -> T): T = block()
