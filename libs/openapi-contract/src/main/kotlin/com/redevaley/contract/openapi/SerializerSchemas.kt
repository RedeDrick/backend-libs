package com.redevaley.contract.openapi

import io.swagger.v3.core.util.Json
import io.swagger.v3.core.util.Yaml
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PolymorphicKind
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind

/**
 * Derives OpenAPI schemas from the kotlinx.serialization descriptors of the real DTOs, so the
 * request and response bodies documented in the spec cannot drift from the Kotlin classes.
 *
 * Every `@Serializable` class becomes a component named after its simple class name; nested
 * classes are referenced with `$ref`. A property is `required` when it has no default value and
 * is not nullable. Custom serializers are described by their primitive kind (an `Instant`
 * serialized as text is a `string`).
 */
object SerializerSchemas {

    /** Schemas, keyed by component name, for [serializers] and every class they reach. */
    fun of(vararg serializers: KSerializer<*>): Map<String, Map<String, Any>> {
        val out = linkedMapOf<String, Map<String, Any>>()
        serializers.forEach { register(it.descriptor, out) }
        return out
    }

    /** YAML for `components.schemas`, to paste in the spec when a DTO is added or changed. */
    fun yaml(vararg serializers: KSerializer<*>): String = Yaml.pretty(of(*serializers))

    /**
     * Compares the schemas of [serializers] with the ones in [contract]. Only structure counts
     * (type, properties, required, items, enum, nullable, additionalProperties): the
     * spec is free to add descriptions, examples and constraints such as `maxLength`.
     */
    fun drift(contract: OpenApiContract, vararg serializers: KSerializer<*>): List<String> {
        val documented = contract.model.components?.schemas.orEmpty()
        return of(*serializers).flatMap { (name, expected) ->
            val schema = documented[name] ?: return@flatMap listOf("components.schemas.$name is missing; generated:\n" + Yaml.pretty(mapOf(name to expected)))
            @Suppress("UNCHECKED_CAST")
            val actual = structure(Json.mapper().convertValue(schema, Map::class.java) as Map<String, Any?>)
            if (actual == structure(expected)) emptyList() else listOf(
                "components.schemas.$name differs from the Kotlin class:\n  expected ${Json.mapper().writeValueAsString(structure(expected))}" +
                    "\n  found    ${Json.mapper().writeValueAsString(actual)}",
            )
        }
    }

    private fun register(descriptor: SerialDescriptor, out: MutableMap<String, Map<String, Any>>) {
        val name = componentName(descriptor)
        if (descriptor.kind != StructureKind.CLASS && descriptor.kind != StructureKind.OBJECT) return
        if (name in out) return
        out[name] = emptyMap() // reserve: recursive types
        val properties = linkedMapOf<String, Any>()
        val required = mutableListOf<String>()
        for (index in 0 until descriptor.elementsCount) {
            val element = descriptor.getElementDescriptor(index)
            val property = descriptor.getElementName(index)
            properties[property] = schemaOf(element, out)
            if (!descriptor.isElementOptional(index) && !element.isNullable) required += property
        }
        out[name] = buildMap {
            put("type", "object")
            if (required.isNotEmpty()) put("required", required)
            put("properties", properties)
        }
    }

    private fun schemaOf(descriptor: SerialDescriptor, out: MutableMap<String, Map<String, Any>>): Map<String, Any> {
        val base = if (descriptor.serialName.removeSuffix("?") == JSON_ELEMENT) {
            emptyMap() // free-form JSON (settings values): any type
        } else {
            kindSchema(descriptor, out)
        }
        if (!descriptor.isNullable) return base
        // OpenAPI 3.0 cannot put `nullable` next to `$ref`; wrap it.
        return if (base.containsKey("\$ref")) mapOf("nullable" to true, "allOf" to listOf(base)) else base + ("nullable" to true)
    }

    private fun kindSchema(descriptor: SerialDescriptor, out: MutableMap<String, Map<String, Any>>): Map<String, Any> =
        when (val kind = descriptor.kind) {
            StructureKind.CLASS, StructureKind.OBJECT -> {
                register(descriptor, out)
                mapOf("\$ref" to "#/components/schemas/${componentName(descriptor)}")
            }
            StructureKind.LIST -> mapOf("type" to "array", "items" to schemaOf(descriptor.getElementDescriptor(0), out))
            StructureKind.MAP -> mapOf("type" to "object", "additionalProperties" to schemaOf(descriptor.getElementDescriptor(1), out))
            SerialKind.ENUM -> mapOf("type" to "string", "enum" to (0 until descriptor.elementsCount).map(descriptor::getElementName))
            is PrimitiveKind -> primitive(kind)
            is PolymorphicKind, SerialKind.CONTEXTUAL -> mapOf("type" to "object")
        }

    private fun primitive(kind: PrimitiveKind): Map<String, Any> = when (kind) {
        PrimitiveKind.BOOLEAN -> mapOf("type" to "boolean")
        PrimitiveKind.BYTE, PrimitiveKind.SHORT, PrimitiveKind.INT -> mapOf("type" to "integer", "format" to "int32")
        PrimitiveKind.LONG -> mapOf("type" to "integer", "format" to "int64")
        PrimitiveKind.FLOAT, PrimitiveKind.DOUBLE -> mapOf("type" to "number")
        PrimitiveKind.CHAR, PrimitiveKind.STRING -> mapOf("type" to "string")
    }

    private fun componentName(descriptor: SerialDescriptor): String =
        descriptor.serialName.removeSuffix("?").substringAfterLast('.').replace('$', '.')
            .substringAfterLast('.')

    private const val JSON_ELEMENT = "kotlinx.serialization.json.JsonElement"

    private val STRUCTURAL = setOf("type", "properties", "required", "items", "enum", "nullable", "additionalProperties", "\$ref", "allOf")

    /** Keeps only the structural keys, recursively, and drops formats the spec may refine. */
    @Suppress("UNCHECKED_CAST")
    private fun structure(schema: Map<String, Any?>): Map<String, Any?> = schema
        .filterKeys { it in STRUCTURAL }
        .filterValues { it != null && it != false && !(it is Collection<*> && it.isEmpty()) }
        .mapValues { (key, value) ->
            when {
                key == "properties" -> (value as Map<String, Any?>).mapValues { structure(it.value as Map<String, Any?>) }
                key == "items" || key == "additionalProperties" && value is Map<*, *> -> structure(value as Map<String, Any?>)
                key == "allOf" -> (value as List<Map<String, Any?>>).map(::structure)
                key == "required" || key == "enum" -> (value as Collection<*>).map(Any?::toString).toSet()
                else -> value
            }
        }
}
