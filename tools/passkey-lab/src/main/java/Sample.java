package com.example.webedge.passkeylab;

import java.security.GeneralSecurityException;
import java.util.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import javax.crypto.*;
import javax.crypto.spec.*;

final class Sample {
    private static final byte[] TEXT = "Summit test".getBytes(StandardCharsets.UTF_8);
    static String seal(byte[] secret) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(secret, "AES"));
        byte[] data = ByteBuffer.allocate(39).put(cipher.getIV()).put(cipher.doFinal(TEXT)).array();
        return "S1-" + Base64.getUrlEncoder().withoutPadding().encodeToString(data);
    }
    static boolean opens(byte[] secret, String input) throws GeneralSecurityException {
        byte[] data = Base64.getUrlDecoder().decode(input.substring(3));
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(secret, "AES"), new GCMParameterSpec(128,data,0,12));
        return Arrays.equals(TEXT, cipher.doFinal(data,12,data.length-12));
    }
}
