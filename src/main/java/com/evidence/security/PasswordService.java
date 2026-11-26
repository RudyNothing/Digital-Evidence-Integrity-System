package com.evidence.security;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

public final class PasswordService {
    private static final int ITERATIONS = 210_000;
    private static final SecureRandom RANDOM = new SecureRandom();
    private PasswordService() {}

    public static String validateStrength(char[] p) {
        if (p == null || p.length < 10 || p.length > 128)
            return "Password must contain 10–128 characters.";
        boolean upper=false, lower=false, digit=false, special=false;
        for (char c : p) {
            if (Character.isUpperCase(c)) upper=true;
            else if (Character.isLowerCase(c)) lower=true;
            else if (Character.isDigit(c)) digit=true;
            else if (!Character.isWhitespace(c)) special=true;
        }
        if (!upper || !lower || !digit || !special)
            return "Include an uppercase letter, lowercase letter, number, and special symbol.";
        return null;
    }

    public static String hash(char[] password) {
        byte[] salt = new byte[16]; RANDOM.nextBytes(salt);
        byte[] derived = derive(password, salt, ITERATIONS);
        return "pbkdf2-sha256$" + ITERATIONS + "$" +
                Base64.getEncoder().encodeToString(salt) + "$" +
                Base64.getEncoder().encodeToString(derived);
    }

    public static boolean verify(char[] password, String encoded) {
        try {
            String[] p = encoded.split("\\$");
            if (p.length != 4 || !p[0].equals("pbkdf2-sha256")) return false;
            int iterations = Integer.parseInt(p[1]);
            if (iterations < 100_000 || iterations > 2_000_000) return false;
            byte[] expected = Base64.getDecoder().decode(p[3]);
            byte[] actual = derive(password, Base64.getDecoder().decode(p[2]), iterations);
            if (expected.length != actual.length) return false;
            int diff=0; for (int i=0;i<actual.length;i++) diff |= actual[i]^expected[i];
            return diff == 0;
        } catch (RuntimeException e) { return false; }
    }

    private static byte[] derive(char[] p, byte[] salt, int iterations) {
        PBEKeySpec spec = new PBEKeySpec(p, salt, iterations, 256);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Password hashing is unavailable.", e);
        } finally { spec.clearPassword(); }
    }
}
