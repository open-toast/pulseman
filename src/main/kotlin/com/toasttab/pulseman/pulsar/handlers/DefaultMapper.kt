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

package com.toasttab.pulseman.pulsar.handlers

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule
import com.fasterxml.jackson.module.kotlin.KotlinModule
import com.toasttab.pulseman.pulsar.handlers.protobuf.NestedPayloadModule
import com.toasttab.pulseman.pulsar.handlers.protobuf.PayloadDecoder

object DefaultMapper {
    /** Base mapper, used where no nested payload decoding is needed. */
    val mapper = build(decoder = null)

    /**
     * Builds a mapper that additionally unfolds embedded protobuf payloads (for example a protobuf
     * `Any`) inline using [decoder]. See [NestedPayloadModule].
     */
    fun withNestedPayloadDecoder(decoder: PayloadDecoder): ObjectMapper = build(decoder)

    private fun build(decoder: PayloadDecoder?): ObjectMapper = ObjectMapper().apply {
        enable(SerializationFeature.WRITE_SELF_REFERENCES_AS_NULL)
        disable(SerializationFeature.FAIL_ON_SELF_REFERENCES)
        disable(SerializationFeature.FAIL_ON_EMPTY_BEANS)
        registerModule(KotlinModule.Builder().build())
        registerModule(JavaTimeModule())
        if (decoder != null) {
            registerModule(NestedPayloadModule(decoder))
        }
    }
}
