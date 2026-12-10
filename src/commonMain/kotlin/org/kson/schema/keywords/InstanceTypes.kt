package org.kson.schema.keywords

import org.kson.value.EmbedBlock
import org.kson.value.KsonObject
import org.kson.value.KsonString
import org.kson.value.KsonValue

/**
 * This value as an object, null if it's not. An embed block counts as an object.
 */
internal fun KsonValue.asObjectInstance(): KsonObject? = when (this) {
    is KsonObject -> this
    is EmbedBlock -> asKsonObject()
    else -> null
}

/**
 * This value as a string, null if it's not. An embed block's contents count as a string.
 */
internal fun KsonValue.asStringInstance(): KsonString? = when (this) {
    is KsonString -> this
    is EmbedBlock -> embedContent
    else -> null
}
