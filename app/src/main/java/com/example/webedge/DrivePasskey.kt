package com.example.webedge

import android.app.Activity
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CreatePublicKeyCredentialResponse
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.credentials.PublicKeyCredential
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

    suspend fun unlock(vault: DriveVault, subject: String): ByteArray {
        val eval = JSONObject().put("first", vault.prfInput(subject))
        val allowed = JSONObject().put("type", "public-key").put("id", vault.credential)
        val request = JSONObject()
            .put("rpId", rp).put("challenge", challenge()).put("userVerification", "required")
            .put("allowCredentials", JSONArray().put(allowed))
            .put("extensions", JSONObject().put("prf", JSONObject().put("eval", eval)))
        val option = GetPublicKeyCredentialOption(request.toString())
        val response = manager.getCredential(activity, GetCredentialRequest(listOf(option)))
        val assertion = JSONObject((response.credential as PublicKeyCredential).authenticationResponseJson)
        require(assertion.getString("id") == vault.credential)
        val encoded = assertion.optJSONObject("clientExtensionResults")?.optJSONObject("prf")
            ?.optJSONObject("results")?.optString("first")
        if (encoded == null || encoded.length != 43) throw MissingDrivePrf()
        return DriveVault.decode(encoded)
    }
}
