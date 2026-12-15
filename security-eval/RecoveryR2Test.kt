package com.example.webedge

import java.io.ByteArrayInputStream
import java.util.concurrent.TimeUnit
import javax.crypto.KeyGenerator

fun main() {
    val keygen = KeyGenerator.getInstance("AES").apply { init(256) }
    val key = keygen.generateKey()
    val other = keygen.generateKey()
    val jpeg = byteArrayOf(-1, -40, -1, 0, 10, 23, -1, -39)
    val blob = ThumbnailCipher.seal(key, 1L, jpeg)
    var count = 0
    fun test(name: String, body: () -> Unit) { body(); count++; println("PASS $name") }
    fun rejects(body: () -> Unit) { check(runCatching(body).isFailure) }
    test("byte exact round trip") { check(ThumbnailCipher.open(key, 1L, blob).contentEquals(jpeg)) }
    test("random IV") { check(!blob.contentEquals(ThumbnailCipher.seal(key, 1L, jpeg))) }
    test("ciphertext not JPEG") { check(!ThumbnailCipher.isLegacy(blob)) }
    test("legacy JPEG recognized") { check(ThumbnailCipher.isLegacy(jpeg)) }
    test("wrong key") { rejects { ThumbnailCipher.open(other, 1L, blob) } }
    test("wrong tab ID") { rejects { ThumbnailCipher.open(key, 2L, blob) } }
    test("tamper") { rejects { ThumbnailCipher.open(key, 1L, blob.clone().apply { this[lastIndex] = (this[lastIndex].toInt() xor 1).toByte() }) } }
    test("truncation") { rejects { ThumbnailCipher.open(key, 1L, blob.copyOf(blob.size - 1)) } }
    test("not JPEG") { rejects { ThumbnailCipher.seal(key, 1L, byteArrayOf(1,2,3)) } }
    test("legacy rejected by encrypted reader") { rejects { ThumbnailCipher.open(key, 1L, jpeg) } }
    test("bounded input") { check(ThumbnailCipher.readBounded(ByteArrayInputStream(blob)).contentEquals(blob)); rejects { ThumbnailCipher.readBounded(ByteArrayInputStream(ByteArray(17 * 1024 * 1024))) } }
    test("versioned preview round trip and legacy separation") {
        val versioned = ThumbnailCipher.seal(key, 1L, jpeg, 42L)
        check(ThumbnailCipher.open(key, 1L, versioned, 42L).contentEquals(jpeg))
        rejects { ThumbnailCipher.open(key, 1L, versioned, 43L) }
        rejects { ThumbnailCipher.open(key, 2L, versioned, 42L) }
        rejects { ThumbnailCipher.open(key, 1L, versioned) }
        rejects { ThumbnailCipher.open(key, 1L, blob, 42L) }
    }
    test("versioned filenames and atomic siblings") {
        val ref = PreviewFileKey(7L, 42L)
        check(ref.name == "tab_7_v42.jpg")
        for (suffix in listOf("", ".bak", ".new")) check(PreviewFileKey.parse(ref.name + suffix) == ref)
        check(PreviewFileKey.parse("tab_7.jpg") == PreviewFileKey(7L))
        check(PreviewFileKey.parse("tab_7_v9223372036854775808.jpg") == null)
        check(PreviewFileKey.parse("../tab_7.jpg") == null)
    }
    val week = TimeUnit.DAYS.toMillis(7)
    test("never backed up") { check(RecoveryReminderPolicy.dueAt(0, week)) }
    test("before threshold") { check(!RecoveryReminderPolicy.dueAt(1, week)) }
    test("at threshold") { check(RecoveryReminderPolicy.dueAt(1, week + 1)) }
    test("clock rollback") { check(RecoveryReminderPolicy.dueAt(week, 1)) }
    println("$count/17 PASS")
}
