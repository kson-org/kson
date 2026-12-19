package org.kson.stdlibx.concurrent

/**
 * Runs [block] while no other thread runs a block under the same [lock], and returns its result.  A thread may
 * enter again under a [lock] it already holds.
 */
internal expect fun <T> withLock(lock: Any, block: () -> T): T
