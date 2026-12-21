package org.kson.stdlibx.concurrent

internal actual fun <T> withLock(lock: Any, block: () -> T): T = synchronized(lock, block)
