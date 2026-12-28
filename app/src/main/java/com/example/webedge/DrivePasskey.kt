package com.example.webedge

import android.app.Activity
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CreatePublicKeyCredentialResponse
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.credentials.PublicKeyCredential
import androidx.credentials.exceptions.*
import androidx.credentials.exceptions.domerrors.*
import androidx.credentials.exceptions.publickeycredential.CreatePublicKeyCredentialDomException
import androidx.credentials.exceptions.publickeycredential.GetPublicKeyCredentialDomException
import org.json.JSONArray
import org.json.JSONObject

internal class MissingDrivePrf : Exception()

internal class DrivePasskey(private val activity: Activity) {
    private val manager = CredentialManager.create(activity)
    private val rp = "summit-passkey.cestmalune.workers.dev"
    private fun challenge() = DriveVault.encode(DriveVault.random(32))

    suspend fun register(): DriveVault {
        val name = "Summit Drive " + challenge().take(8)
        val request = JSONObject()
            .put("rp", JSONObject().put("id", rp).put("name", "Summit Drive"))
            .put("user", JSONObject().put("id", challenge()).put("name", name).put("displayName", name))
            .put("challenge", challenge())
            .put("pubKeyCredParams", JSONArray().put(JSONObject().put("type", "public-key").put("alg", -7)))
            .put("authenticatorSelection", JSONObject().put("residentKey", "required").put("userVerification", "required"))
            .put("extensions", JSONObject().put("prf", JSONObject()))
        val result = manager.createCredential(activity, CreatePublicKeyCredentialRequest(request.toString()))
            as CreatePublicKeyCredentialResponse
        return DriveVault(JSONObject(result.registrationResponseJson).getString("id"), challenge())
    }

    private suspend fun assertion(vault: DriveVault?, subject: String, picker: Boolean): JSONObject {
        val request = DriveAssertion.request(rp, challenge(), vault, subject, picker)
        val option = GetPublicKeyCredentialOption(request.toString())
        val response = manager.getCredential(activity, GetCredentialRequest(listOf(option)))
        return JSONObject((response.credential as PublicKeyCredential).authenticationResponseJson)
    }

    // First enrollment only: #1054 could leave a credential without a local binding.
    // Learn its public ID before deriving the S2 input, which depends on that ID.
    suspend fun chooseExisting(subject: String): DriveVault {
        val selected = assertion(null, subject, true)
        return DriveVault(selected.getString("id"), challenge())
    }

    suspend fun unlock(vault: DriveVault, subject: String, picker: Boolean): ByteArray =
        DriveAssertion.secret(vault, assertion(vault, subject, picker))
}

internal class WrongDrivePasskey : Exception()

internal object DriveAssertion {
    fun request(rp: String, challenge: String, vault: DriveVault?, subject: String, picker: Boolean): JSONObject {
        val request = JSONObject().put("rpId", rp).put("challenge", challenge).put("userVerification", "required")
        if (vault == null) {
            require(picker)
            return request
        }
        if (!picker) {
            val allowed = JSONObject().put("type", "public-key").put("id", vault.credential)
            request.put("allowCredentials", JSONArray().put(allowed))
        }
        val eval = JSONObject().put("first", vault.prfInput(subject))
        return request.put("extensions", JSONObject().put("prf", JSONObject().put("eval", eval)))
    }

    fun secret(vault: DriveVault, assertion: JSONObject): ByteArray {
        if (assertion.getString("id") != vault.credential) throw WrongDrivePasskey()
        val encoded = assertion.optJSONObject("clientExtensionResults")?.optJSONObject("prf")
            ?.optJSONObject("results")?.optString("first")
        if (encoded == null || encoded.length != 43) throw MissingDrivePrf()
        return DriveVault.decode(encoded)
    }

    // Stable labels across R8 builds. Never display provider messages or credential material.
    fun error(e: Exception): String = when (e) {
        is CreateCredentialCancellationException, is GetCredentialCancellationException -> "CANCEL"
        is CreateCredentialInterruptedException, is GetCredentialInterruptedException -> "INTERRUPTED"
        is NoCredentialException -> "NO_KEY"
        is CreateCredentialNoCreateOptionException -> "NO_PROVIDER"
        is CreatePublicKeyCredentialDomException -> dom(e.domError)
        is GetPublicKeyCredentialDomException -> dom(e.domError)
        else -> "PROVIDER"
    }

    private fun dom(error: DomError) = when (error) {
        is SecurityError -> "SECURITY"
        is NotAllowedError -> "NOT_ALLOWED"
        is InvalidStateError -> "INVALID_STATE"
        is NotSupportedError -> "UNSUPPORTED"
        is NetworkError -> "NETWORK"
        is TimeoutError -> "TIMEOUT"
        else -> "DOM"
    }
}
