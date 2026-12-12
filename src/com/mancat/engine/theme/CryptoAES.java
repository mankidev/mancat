package com.mancat.engine.theme;

import com.mancat.engine.net.Charsets;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.security.MessageDigest;

public final class CryptoAES {
    private CryptoAES() {
    }

    public static String decrypt(byte[] ciphertext, byte[] salt, String password) {
        try {
            byte[] pass = password.getBytes(Charsets.UTF_8);
            byte[] keyAndIv = evpBytesToKey(pass, salt, 48);
            byte[] key = new byte[32];
            byte[] iv = new byte[16];
            System.arraycopy(keyAndIv, 0, key, 0, 32);
            System.arraycopy(keyAndIv, 32, iv, 0, 16);

            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
            return new String(cipher.doFinal(ciphertext), Charsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    private static byte[] evpBytesToKey(byte[] password, byte[] salt, int length) throws Exception {
        MessageDigest md5 = MessageDigest.getInstance("MD5");
        byte[] out = new byte[length];
        byte[] block = new byte[0];
        int filled = 0;
        while (filled < length) {
            md5.reset();
            md5.update(block);
            md5.update(password);
            md5.update(salt);
            block = md5.digest();
            int take = Math.min(block.length, length - filled);
            System.arraycopy(block, 0, out, filled, take);
            filled += take;
        }
        return out;
    }

    public static String decryptPbkdf2(byte[] ciphertext, byte[] salt, byte[] iv,
                                       String passphrase, int iterations, int keyBytes) {
        try {
            byte[] key = pbkdf2Sha512(passphrase.getBytes(Charsets.UTF_8), salt, iterations, keyBytes);
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
            return new String(cipher.doFinal(ciphertext), Charsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    private static byte[] pbkdf2Sha512(byte[] password, byte[] salt, int iterations, int length)
            throws Exception {
        Mac mac = Mac.getInstance("HmacSHA512");
        mac.init(new SecretKeySpec(password, "HmacSHA512"));
        int blockSize = mac.getMacLength();
        byte[] out = new byte[length];
        int filled = 0;
        for (int block = 1; filled < length; block++) {
            mac.update(salt);
            mac.update(new byte[]{
                (byte) (block >>> 24), (byte) (block >>> 16), (byte) (block >>> 8), (byte) block});
            byte[] u = mac.doFinal();
            byte[] acc = u.clone();
            for (int i = 1; i < iterations; i++) {
                u = mac.doFinal(u);
                for (int j = 0; j < blockSize; j++) acc[j] ^= u[j];
            }
            int take = Math.min(blockSize, length - filled);
            System.arraycopy(acc, 0, out, filled, take);
            filled += take;
        }
        return out;
    }

    public static byte[] hexToBytes(String hex) {
        if (hex == null) return new byte[0];
        String h = hex.trim();
        int n = h.length() / 2;
        byte[] out = new byte[n];
        for (int i = 0; i < n; i++) {
            out[i] = (byte) Integer.parseInt(h.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }
}
