package com.example.webedge

import android.content.SharedPreferences
import com.example.webedge.PermissionState.*
import com.example.webedge.SiteCapability.*
import java.lang.reflect.Proxy
import javax.crypto.KeyGenerator
import org.junit.Assert.*
import org.junit.Test

class SitePermissionsTest {
    private val origin = "https://shop.example.org"
    private val disk = mutableMapOf<String, String>()
    private var failWrite = false
    private fun <T : Any> proxy(type: Class<T>, call: (String, Array<out Any?>?) -> Any?): T =
        checkNotNull(type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args -> call(method.name, args) }))

    private fun editor(): SharedPreferences.Editor {
        val copy = disk.toMutableMap()
        lateinit var edit: SharedPreferences.Editor
        edit = proxy(SharedPreferences.Editor::class.java) { name, args ->
            when (name) {
                "putString" -> edit.also { copy[args!![0] as String] = args[1] as String }
                "remove" -> edit.also { copy.remove(args!![0]) }
                "commit" -> if (failWrite) false else { disk.clear(); disk.putAll(copy); true }
                else -> error(name)
            }
        }
        return edit
    }

    private val sp = proxy(SharedPreferences::class.java) { name, args ->
        when (name) {
            "getAll" -> disk.toMap()
            "getString" -> disk[args!![0]] ?: args[1]
            "edit" -> editor()
            else -> error(name)
        }
    }
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private fun vault() = SitePermissionVault(sp) { key }

    @Test fun migrateWithoutWidening() {
        disk["perm_media_$origin"] = "allow"
        disk["perm_geo_$origin/"] = "allow"
        disk["perm_media_https://a.example.org"] = "deny"
        disk["perm_media_https://other.example.org"] = "allow"
        disk["perm_geo_https://SHOP.example.org:443"] = "deny"
        disk["perm_geo_https://example.org/bad"] = "allow"
        disk["perm_geo_http://example.org:8080/"] = "allow"
        disk["unrelated"] = "untouched"
        val rows = vault().entries()!!
        assertEquals(3, rows.size)
        assertEquals(SitePermissions(ASK, ASK, DENY), rows[origin])
        assertEquals(SitePermissions(DENY, DENY, ASK), rows["https://a.example.org"])
        assertEquals(ALLOW, rows["http://example.org:8080"]?.location)
        assertEquals(setOf(SitePermissionVault.NAME, "unrelated"), disk.keys)
        assertEquals("untouched", disk["unrelated"])
        assertFalse(disk.values.any { it.contains("example.org") || it.contains("ALLOW") })
        assertEquals(rows, vault().entries())
    }

    @Test fun failedMigrationKeepsLegacyAndNeverGrants() {
        disk["perm_geo_$origin"] = "allow"
        failWrite = true
        assertNull(vault().lookup(origin, false))
        assertEquals(mapOf("perm_geo_$origin" to "allow"), disk)
        failWrite = false
        assertEquals(ALLOW, vault().lookup(origin, false)?.location)
    }

    @Test fun tamperOrMissingKeyNeverFallsBackToPlaintext() {
        assertTrue(vault().update(origin, CAMERA, ALLOW))
        val encrypted = disk.getValue(SitePermissionVault.NAME)
        val unavailable = SitePermissionVault(sp) { error("unavailable") }
        assertNull(unavailable.lookup(origin, false))
        assertFalse(unavailable.update(origin, MICROPHONE, ALLOW))
        assertEquals(encrypted, disk[SitePermissionVault.NAME])
        val i = encrypted.lastIndexOf(':') + 1
        disk[SitePermissionVault.NAME] = encrypted.replaceRange(i,i+1,if (encrypted[i]=='A') "B" else "A")
        disk["perm_geo_$origin"] = "allow"
        val bad = vault()
        assertNull(bad.entries())
        assertFalse(bad.update(origin, CAMERA, DENY))
        assertTrue(bad.reset())
        assertTrue(disk.isEmpty())
    }

    @Test fun independentAndLastAskRemovesRow() {
        val v = vault()
        assertTrue(v.update(origin, CAMERA, ALLOW))
        val first = disk.getValue(SitePermissionVault.NAME)
        assertTrue(v.update(origin, MICROPHONE, DENY))
        assertTrue(v.update(origin, LOCATION, DENY))
        assertEquals(SitePermissions(ALLOW,DENY,DENY), vault().lookup(origin,false))
        assertTrue(v.update(origin, LOCATION, ASK))
        assertTrue(v.update(origin, MICROPHONE, ASK))
        assertNotEquals(first, disk.getValue(SitePermissionVault.NAME))
        assertEquals(SitePermissions(camera=ALLOW), vault().lookup(origin,false))
        assertTrue(v.update(origin, CAMERA, ASK))
        assertTrue(vault().entries()!!.isEmpty())
    }

    @Test fun originBoundariesAndDefaultPorts() {
        assertEquals(origin, SiteOrigin.fromUrl("https://SHOP.example.org:443/news?a=1#fragment"))
        assertEquals("http://[::1]:8000", SiteOrigin.parse("http://[::1]:8000/"))
        for (invalid in listOf("file:///a", "null", "https://user@host", "$origin/path", "$origin:65536"))
            assertNull(SiteOrigin.parse(invalid))
        val v = vault()
        assertTrue(v.update(origin, CAMERA, ALLOW))
        for (other in listOf("http://shop.example.org", "https://example.org", "https://www.shop.example.org", "$origin:8443"))
            assertEquals(ASK, v.lookup(other, false)?.camera)
    }

    @Test fun privateSessionDoesNotReadNormalGrants() {
        assertTrue(vault().update(origin, CAMERA, ALLOW))
        val before = disk.toMap()
        val session = SitePermissionVault(sp) { error("private read touched the key") }
        assertEquals(SitePermissions(), session.lookup(origin, true))
        assertEquals(before, disk)
    }

    @Test fun moreThanTwelveAndRevocation() {
        val v = vault()
        repeat(25) { assertTrue(v.update("https://s$it.example.org", LOCATION, ALLOW)) }
        assertEquals(25, vault().entries()!!.size)
        val pending = v.revision
        assertTrue(v.reset())
        assertNotEquals(pending, v.revision)
        assertTrue(vault().entries()!!.isEmpty())
    }

    @Test fun grantIsIntersectionOfRequestedApprovedAndRuntime() {
        val video = CaptureDevice.VIDEO
        val audio = CaptureDevice.AUDIO
        val all = setOf(video, audio)
        val mixed = arrayOf(video.resource, audio.resource, "unsupported", audio.resource)
        assertArrayEquals(arrayOf(audio.resource), CaptureDevice.granted(mixed, setOf(audio)) { true })
        assertArrayEquals(arrayOf(video.resource), CaptureDevice.granted(mixed, all) { it == video.permission })
        assertTrue(CaptureDevice.granted(arrayOf(audio.resource), setOf(video)) { true }.isEmpty())
        assertTrue(CaptureDevice.granted(mixed, all) { false }.isEmpty())
        assertTrue(CaptureDevice.granted(arrayOf("unknown"), all) { true }.isEmpty())
    }

    @Test fun softwareVersionIsNotInferredFromBrand() {
        assertEquals("Android 16", DeviceSecurityInfo.osLabel("HONOR","HONOR","build-id", "16"))
        assertEquals("One UI 8.1 (firmware)", DeviceSecurityInfo.osLabel("Samsung","Samsung","One UI 8.1", "16"))
    }
}
