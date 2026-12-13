package com.redevaley.contract.openapi

import kotlinx.serialization.Serializable
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SerializerSchemasTest {
    @Serializable
    enum class Kind { A, B }

    @Serializable
    data class Child(val name: String)

    @Serializable
    data class Parent(
        val id: Int,
        val total: Long,
        val ratio: Double,
        val active: Boolean,
        val kind: Kind,
        val tags: List<String>,
        val counters: Map<String, Long>,
        val child: Child,
        val maybe: Child? = null,
        val note: String? = null,
        val withDefault: String = "x",
        val free: kotlinx.serialization.json.JsonElement? = null,
    )

    @Test
    fun `generates components from the real serializers`() {
        val schemas = SerializerSchemas.of(Parent.serializer())
        assertEquals(setOf("Parent", "Child"), schemas.keys)
        val parent = schemas.getValue("Parent")
        assertEquals(listOf("id", "total", "ratio", "active", "kind", "tags", "counters", "child"), parent["required"])
        @Suppress("UNCHECKED_CAST")
        val properties = parent["properties"] as Map<String, Map<String, Any>>
        assertEquals(mapOf("type" to "integer", "format" to "int64"), properties["total"])
        assertEquals(mapOf("type" to "string", "enum" to listOf("A", "B")), properties["kind"])
        assertEquals(mapOf("\$ref" to "#/components/schemas/Child"), properties["child"])
        assertEquals(mapOf("nullable" to true, "allOf" to listOf(mapOf("\$ref" to "#/components/schemas/Child"))), properties["maybe"])
        assertEquals(mapOf("type" to "string", "nullable" to true), properties["note"])
        assertEquals(mapOf("nullable" to true), properties["free"])
        assertTrue("Child:" in SerializerSchemas.yaml(Parent.serializer()))
    }

    @Test
    fun `drift is empty when the spec matches and names the property when it does not`() {
        val generated = SerializerSchemas.yaml(Child.serializer()).lines().joinToString("\n") { "    $it" }
        val spec = """
            |openapi: 3.0.3
            |info: {title: t, version: '1'}
            |paths: {}
            |components:
            |  schemas:
            |$generated
            """.trimMargin()
        assertEquals(emptyList(), SerializerSchemas.drift(OpenApiContract.parse(spec), Child.serializer()))
        val refined = """
            |type: "string"
            |          description: free text
            |          maxLength: 16
            """.trimMargin()
        val described = spec.replace("""type: "string"""", refined)
        assertEquals(emptyList(), SerializerSchemas.drift(OpenApiContract.parse(described), Child.serializer()))
        val renamed = spec.replace("name", "title")
        assertTrue(SerializerSchemas.drift(OpenApiContract.parse(renamed), Child.serializer()).single().contains("differs"))
        val missing = OpenApiContract.parse(
            """
            |openapi: 3.0.3
            |info: {title: t, version: '1'}
            |paths: {}
            """.trimMargin(),
        )
        assertTrue(SerializerSchemas.drift(missing, Child.serializer()).single().contains("missing"))
    }
}
