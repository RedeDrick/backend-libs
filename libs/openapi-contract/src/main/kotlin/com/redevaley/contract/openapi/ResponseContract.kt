package com.redevaley.contract.openapi

import com.atlassian.oai.validator.OpenApiInteractionValidator
import com.atlassian.oai.validator.model.Request
import com.atlassian.oai.validator.model.SimpleResponse
import com.atlassian.oai.validator.report.ValidationReport

/**
 * Validates real HTTP responses against an [OpenApiContract]: the status must be documented
 * for the operation, the body must match its schema and documented required headers
 * (`X-Request-ID`) must be present.
 */
class ResponseContract(contract: OpenApiContract) {
    private val validator = OpenApiInteractionValidator.createForInlineApiSpecification(contract.text).build()

    /** Problems found in one response; empty means it conforms. [path] is the concrete request path. */
    fun validate(
        method: String,
        path: String,
        status: Int,
        headers: Map<String, List<String>>,
        body: String?,
    ): List<String> {
        val builder = SimpleResponse.Builder.status(status)
        headers.forEach { (name, values) -> builder.withHeader(name, values) }
        val contentType = headers.entries.firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }?.value?.firstOrNull()
        if (contentType != null) builder.withContentType(contentType)
        if (!body.isNullOrEmpty()) builder.withBody(body)
        val report = validator.validateResponse(path.substringBefore('?'), Request.Method.valueOf(method.uppercase()), builder.build())
        return report.messages
            .filter { it.level == ValidationReport.Level.ERROR }
            // A HEAD response never has a body (RFC 9110); its documented schema describes the GET.
            .filterNot { method.equals("HEAD", ignoreCase = true) && it.key == "validation.response.body.missing" }
            .map { "${it.key}: ${it.message}" }
    }
}
