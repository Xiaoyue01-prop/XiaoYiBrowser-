package com.example.webedge

import androidx.credentials.exceptions.CreateCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import androidx.credentials.exceptions.domerrors.SecurityError
import androidx.credentials.exceptions.publickeycredential.CreatePublicKeyCredentialDomException
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DriveAssertionTest {
    private val vault = DriveVault("YWJj", DriveVault.encode(ByteArray(32)))
    private fun request(picker: Boolean, target: DriveVault? = vault) =
        DriveAssertion.request("site.example", "fresh", target, "account", picker)

    @Test fun discoverOnlyOnExplicitRequest() {
        val pick = request(true, null)
        assertFalse(pick.has("allowCredentials"))
        assertFalse(pick.has("extensions"))
        assertEquals("required", pick.getString("userVerification"))
        assertThrows(IllegalArgumentException::class.java) { request(false, null) }
    }

    @Test fun pickerPreservesPrfAndVerification() {
        val normal = request(false)
        val pick = request(true)
        assertEquals(vault.credential, normal.getJSONArray("allowCredentials").getJSONObject(0).getString("id"))
        assertFalse(pick.has("allowCredentials"))
        for (item in listOf(normal, pick)) {
            assertEquals("required", item.getString("userVerification"))
            assertEquals("site.example", item.getString("rpId"))
            assertEquals(vault.prfInput("account"), item.getJSONObject("extensions")
                .getJSONObject("prf").getJSONObject("eval").getString("first"))
        }
    }

    @Test fun credentialMustMatchBeforeUsingPrf() {
        val result = JSONObject().put("id", "YWJk")
        assertThrows(WrongDrivePasskey::class.java) { DriveAssertion.secret(vault, result) }
        result.put("id", vault.credential)
        assertThrows(MissingDrivePrf::class.java) { DriveAssertion.secret(vault, result) }
        val bytes = ByteArray(32) { it.toByte() }
        val prf = JSONObject().put("results", JSONObject().put("first", DriveVault.encode(bytes)))
        result.put("clientExtensionResults", JSONObject().put("prf", prf))
        assertArrayEquals(bytes, DriveAssertion.secret(vault, result))
    }

    @Test fun diagnosisUsesFixedLabelsOnly() {
        assertEquals("CANCEL", DriveAssertion.error(CreateCredentialCancellationException("hidden")))
        assertEquals("CANCEL", DriveAssertion.error(GetCredentialCancellationException("hidden")))
        assertEquals("NO_KEY", DriveAssertion.error(NoCredentialException("hidden")))
        assertEquals("SECURITY", DriveAssertion.error(CreatePublicKeyCredentialDomException(SecurityError(), "hidden")))
    }
}
