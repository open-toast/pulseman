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

import com.toasttab.protokt.Timestamp
import com.toasttab.protokt.rt.Bytes
import com.toasttab.protokt.rt.KtMessage
import com.toasttab.protokt.rt.KtMessageSerializer
import com.toasttab.pulseman.entities.JarLoaderType
import com.toasttab.pulseman.jars.JarLoader
import com.toasttab.pulseman.jars.RunTimeJarLoader
import io.mockk.every
import io.mockk.mockk
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import com.toasttab.protokt.Any as ProtoktAny

/**
 * Verifies that a protobuf `Any` payload embedded in a message is decoded and displayed inline when
 * the message is pretty printed, rather than left as opaque bytes.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class NestedPayloadTest {

    private lateinit var runTimeJarLoader: RunTimeJarLoader

    @BeforeEach
    fun setup() {
        // A real JarLoader backed by the current classloader so protokt classes can be resolved by name.
        val jarLoader = JarLoader(emptyArray())
        runTimeJarLoader = mockk()
        every { runTimeJarLoader.getJarLoader(JarLoaderType.PROTOKT) } returns jarLoader
    }

    private fun anyWrapping(className: String, bytes: ByteArray): ProtoktAny =
        ProtoktAny.Deserializer {
            typeUrl = "type.googleapis.com/$className"
            value = Bytes(bytes)
        }

    @Test
    fun `ProtoktAnyRecognizer handles the protokt Any type`() {
        assertThat(ProtoktAnyRecognizer.handles(ProtoktAny::class.java)).isTrue()
        assertThat(ProtoktAnyRecognizer.handles(Timestamp::class.java)).isFalse()
    }

    @Test
    fun `ProtoktAnyRecognizer extracts type url, class name and bytes`() {
        val payloadBytes = byteArrayOf(1, 2, 3)
        val any = anyWrapping("com.toasttab.protokt.Timestamp", payloadBytes)

        val extracted = ProtoktAnyRecognizer.extract(any)

        assertThat(extracted).isNotNull
        assertThat(extracted!!.typeIdentifier).isEqualTo("type.googleapis.com/com.toasttab.protokt.Timestamp")
        assertThat(extracted.className).isEqualTo("com.toasttab.protokt.Timestamp")
        assertThat(extracted.bytes).isEqualTo(payloadBytes)
    }

    @Test
    fun `prettyPrint unfolds a nested Any payload inline`() {
        val timestamp = Timestamp.Deserializer { seconds = 1785174983L; nanos = 310697000 }
        val any = anyWrapping("com.toasttab.protokt.Timestamp", timestamp.serialize())

        val handler = KTMessageHandler(ProtoktAny::class.java, runTimeJarLoader)
        val result = handler.prettyPrint(any)

        // The wrapper is replaced with the decoded contents, tagged with the type it was decoded as.
        assertThat(result).contains("\"@type\" : \"type.googleapis.com/com.toasttab.protokt.Timestamp\"")
        assertThat(result).contains("\"seconds\" : 1785174983")
        assertThat(result).contains("\"nanos\" : 310697000")
        // The raw protokt Any bean fields should no longer be present.
        assertThat(result).doesNotContain("value\$protokt_runtime")
    }

    @Test
    fun `prettyPrint unfolds an Any carried as a field of an outer message`() {
        // Mirrors the real case (for example a GuestEvent whose eventPayload is an Any) where the
        // wrapper is a field of the message being displayed rather than the top level message.
        val timestamp = Timestamp.Deserializer { seconds = 100L; nanos = 5 }
        val eventPayload = anyWrapping("com.toasttab.protokt.Timestamp", timestamp.serialize())
        val outer = TestEventWithPayload(eventName = "party-new-order", eventPayload = eventPayload)

        val handler = KTMessageHandler(ProtoktAny::class.java, runTimeJarLoader)
        val result = handler.prettyPrint(outer)

        // The outer message's own fields are still present.
        assertThat(result).contains("\"eventName\" : \"party-new-order\"")
        // The nested Any field is decoded inline.
        assertThat(result).contains("\"@type\" : \"type.googleapis.com/com.toasttab.protokt.Timestamp\"")
        assertThat(result).contains("\"seconds\" : 100")
        assertThat(result).doesNotContain("value\$protokt_runtime")
    }

    @Test
    fun `prettyPrint recurses through an Any nested inside another Any`() {
        val timestamp = Timestamp.Deserializer { seconds = 42L; nanos = 0 }
        val inner = anyWrapping("com.toasttab.protokt.Timestamp", timestamp.serialize())
        val outer = anyWrapping("com.toasttab.protokt.Any", inner.serialize())

        val handler = KTMessageHandler(ProtoktAny::class.java, runTimeJarLoader)
        val result = handler.prettyPrint(outer)

        assertThat(result).contains("\"@type\" : \"type.googleapis.com/com.toasttab.protokt.Any\"")
        assertThat(result).contains("\"@type\" : \"type.googleapis.com/com.toasttab.protokt.Timestamp\"")
        assertThat(result).contains("\"seconds\" : 42")
    }

    @Test
    fun `prettyPrint falls back to raw output when the payload type is unknown`() {
        val any = anyWrapping("com.example.NotOnTheClasspath", byteArrayOf(1, 2, 3))

        val handler = KTMessageHandler(ProtoktAny::class.java, runTimeJarLoader)
        val result = handler.prettyPrint(any)

        // The type could not be resolved, so the wrapper serializes as it did before.
        assertThat(result).contains("com.example.NotOnTheClasspath")
        assertThat(result).contains("typeUrl")
    }
}

/**
 * A stand in for an outer message (such as a GuestEvent) that carries a protobuf `Any` as one of its
 * fields, used to verify the payload is unfolded when nested rather than only at the top level.
 */
private data class TestEventWithPayload(
    val eventName: String,
    val eventPayload: ProtoktAny,
    override val messageSize: Int = 0
) : KtMessage {
    override fun serialize(serializer: KtMessageSerializer) {}
}
