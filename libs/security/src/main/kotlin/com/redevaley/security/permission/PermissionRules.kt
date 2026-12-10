package com.redevaley.security.permission

/** Resolves the most specific permission first; a denial wins at equal specificity. */
fun permissionAllowed(permissions: Collection<String>, requested: String): Boolean {
    val node = requested.trim().lowercase()
    require(node.isNotEmpty() && !node.startsWith('^') && !node.startsWith('-')) {
        "requested permission is invalid"
    }
    val normalized = permissions.map { it.trim().lowercase() }.toSet()
    val candidates = buildList {
        add(node)
        add("$node.*")
        var parent = node
        while (parent.contains('.')) {
            parent = parent.substringBeforeLast('.')
            add("$parent.*")
        }
        add("*")
    }
    for (candidate in candidates) {
        if ("^$candidate" in normalized || "-$candidate" in normalized) return false
        if (candidate in normalized) return true
    }
    return false
}
