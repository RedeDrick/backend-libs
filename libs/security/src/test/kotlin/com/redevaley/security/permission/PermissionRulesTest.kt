package com.redevaley.security.permission

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PermissionRulesTest {
    @Test
    fun `specific denial overrides broad grant`() {
        assertFalse(permissionAllowed(setOf("*", "^admin.servers.delete"), "admin.servers.delete"))
        assertTrue(permissionAllowed(setOf("*", "^admin.servers.delete"), "admin.servers.read"))
    }

    @Test
    fun `specific grant overrides broad denial`() {
        assertTrue(permissionAllowed(setOf("^admin.*", "admin.servers.read"), "admin.servers.read"))
        assertFalse(permissionAllowed(setOf("^admin.*", "admin.servers.read"), "admin.servers.delete"))
    }

    @Test
    fun `denial wins over grant at same specificity`() {
        assertFalse(permissionAllowed(setOf("admin.servers.*", "-admin.servers.*"), "admin.servers.read"))
        assertFalse(permissionAllowed(setOf("admin.servers.read", "^admin.servers.read"), "admin.servers.read"))
    }
}
