/*
 * Copyright (c) 2021 Toast Inc.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.toasttab.pulseman.pulsar.handlers.protobuf

/**
 * A nested protobuf message that is embedded in a wrapper as an opaque byte payload, along with the
 * identifier needed to work out which class to decode it as.
 *
 * @param typeIdentifier the raw identifier as it appeared on the wrapper, kept for display/debugging
 * @param className the fully qualified class name the payload should be deserialized as
 * @param bytes the serialized payload
 */
data class NestedPayload(
    val typeIdentifier: String,
    val className: String,
    val bytes: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is NestedPayload) return false
        return typeIdentifier == other.typeIdentifier &&
            className == other.className &&
            bytes.contentEquals(other.bytes)
    }

    override fun hashCode(): Int {
        var result = typeIdentifier.hashCode()
        result = 31 * result + className.hashCode()
        result = 31 * result + bytes.contentHashCode()
        return result
    }
}

/**
 * Recognizes wrapper messages that carry a nested protobuf payload (for example a protobuf `Any`) so
 * the payload can be decoded and displayed inline rather than as opaque bytes.
 *
 * This is the extension point for supporting new envelope conventions: implement [handles]/[extract]
 * for the wrapper type and add the implementation to the list used by [NestedPayloadModule].
 */
interface NestedPayloadRecognizer {
    /**
     * @return true if values of [cls] are an envelope this recognizer can unpack. Used to decide
     * whether to intercept the type during serialization, so it must only inspect the class.
     */
    fun handles(cls: Class<*>): Boolean

    /**
     * Pulls the nested payload out of an envelope [value] that was previously accepted by [handles].
     *
     * @return the extracted payload, or null if the value did not have the expected shape.
     */
    fun extract(value: Any): NestedPayload?
}

/**
 * Recognizes the protokt generated `com.toasttab.protokt.Any` well known type.
 *
 * The class is loaded at runtime from a child class loader and is not on the application classpath,
 * so it is matched by name and its fields are read reflectively. The type url has the shape
 * `type.googleapis.com/<fully.qualified.ClassName>`; the prefix is stripped to get the class to
 * decode the payload as.
 */
object ProtoktAnyRecognizer : NestedPayloadRecognizer {
    private const val ANY_CLASS_NAME = "com.toasttab.protokt.Any"
    private const val TYPE_URL_PREFIX = "type.googleapis.com/"

    override fun handles(cls: Class<*>): Boolean = cls.name == ANY_CLASS_NAME

    override fun extract(value: Any): NestedPayload? {
        val typeUrl = runCatching {
            value.javaClass.getMethod("getTypeUrl").invoke(value) as? String
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: return null

        val bytes = runCatching {
            val bytesHolder = value.javaClass.getMethod("getValue").invoke(value) ?: return@runCatching null
            bytesHolder.javaClass.getMethod("getBytes").invoke(bytesHolder) as? ByteArray
        }.getOrNull() ?: return null

        val className = typeUrl.substringAfterLast(TYPE_URL_PREFIX).takeIf { it.isNotBlank() } ?: return null

        return NestedPayload(typeIdentifier = typeUrl, className = className, bytes = bytes)
    }
}
