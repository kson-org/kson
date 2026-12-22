package org.kson.jetbrains

import com.intellij.DynamicBundle
import org.jetbrains.annotations.Nls
import org.jetbrains.annotations.NonNls
import org.jetbrains.annotations.PropertyKey

@NonNls
private const val BUNDLE = "messages.KsonBundle"

object KsonBundle {
    private val delegate = DynamicBundle(KsonBundle::class.java, BUNDLE)

    @Suppress("SpreadOperator")
    @JvmStatic
    fun message(@PropertyKey(resourceBundle = BUNDLE) key: String, vararg params: Any): @Nls String =
        delegate.getMessage(key, *params)
}
