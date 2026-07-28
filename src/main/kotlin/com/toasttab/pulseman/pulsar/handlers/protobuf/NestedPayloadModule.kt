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

import com.fasterxml.jackson.core.JsonGenerator
import com.fasterxml.jackson.databind.BeanDescription
import com.fasterxml.jackson.databind.JsonSerializer
import com.fasterxml.jackson.databind.SerializationConfig
import com.fasterxml.jackson.databind.SerializerProvider
import com.fasterxml.jackson.databind.module.SimpleModule
import com.fasterxml.jackson.databind.ser.BeanSerializerModifier

/**
 * Decodes a nested protobuf payload into its message object so it can be displayed inline.
 *
 * @return the decoded message, or null if the class could not be resolved/deserialized. Returning
 * null makes the wrapper fall back to its raw representation so no information is lost.
 */
fun interface PayloadDecoder {
    fun decode(payload: NestedPayload): Any?
}

/**
 * Jackson module that unfolds embedded protobuf payloads (for example a protobuf `Any`) when a
 * message is pretty printed. Without it these payloads serialize as opaque bytes and their contents
 * are hidden.
 *
 * A wrapper is matched by [recognizers]; the extracted bytes are decoded by [decoder] and the
 * resulting message is serialized in place of the raw bytes. If the type cannot be resolved or
 * decoded the wrapper falls back to its default (raw) serialization so nothing is lost.
 */
class NestedPayloadModule(
    private val decoder: PayloadDecoder,
    private val recognizers: List<NestedPayloadRecognizer> = listOf(ProtoktAnyRecognizer)
) : SimpleModule() {

    override fun setupModule(context: SetupContext) {
        super.setupModule(context)
        context.addBeanSerializerModifier(object : BeanSerializerModifier() {
            override fun modifySerializer(
                config: SerializationConfig,
                beanDesc: BeanDescription,
                serializer: JsonSerializer<*>
            ): JsonSerializer<*> {
                val recognizer = recognizers.firstOrNull { it.handles(beanDesc.beanClass) }
                    ?: return serializer
                @Suppress("UNCHECKED_CAST")
                return NestedPayloadSerializer(recognizer, decoder, serializer as JsonSerializer<Any>)
            }
        })
    }
}

/**
 * Serializes a wrapper message by decoding its nested payload and writing it inline. Falls back to
 * [rawSerializer] (the wrapper's default serialization) whenever the payload cannot be unfolded.
 */
private class NestedPayloadSerializer(
    private val recognizer: NestedPayloadRecognizer,
    private val decoder: PayloadDecoder,
    private val rawSerializer: JsonSerializer<Any>
) : JsonSerializer<Any>() {

    override fun serialize(value: Any, gen: JsonGenerator, serializers: SerializerProvider) {
        val payload = recognizer.extract(value)
        val decoded = payload?.let {
            runCatching { decoder.decode(it) }.getOrNull()
        }

        if (payload == null || decoded == null) {
            rawSerializer.serialize(value, gen, serializers)
            return
        }

        gen.writeStartObject()
        gen.writeStringField(TYPE_FIELD, payload.typeIdentifier)
        gen.writeFieldName(VALUE_FIELD)
        // Route back through the provider so any further nested payloads unfold as well.
        serializers.defaultSerializeValue(decoded, gen)
        gen.writeEndObject()
    }

    companion object {
        private const val TYPE_FIELD = "@type"
        private const val VALUE_FIELD = "value"
    }
}
