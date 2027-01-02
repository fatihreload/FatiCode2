package com.fatix.faticode;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.util.Date;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x500.X500NameBuilder;
import org.bouncycastle.asn1.x500.style.BCStyle;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.crypto.digests.Blake2bDigest;
import org.bouncycastle.crypto.engines.XSalsa20Engine;
import org.bouncycastle.crypto.macs.Poly1305;
import org.bouncycastle.crypto.params.KeyParameter;
import org.bouncycastle.crypto.params.ParametersWithIV;
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters;
import org.bouncycastle.crypto.params.X25519PublicKeyParameters;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

/** Release keystore creation, and the libsodium "sealed box" GitHub requires for secrets. */
public final class Signing {
    private Signing() {}

    public static byte[] newKeystore(String alias, char[] password, String owner) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair pair = generator.generateKeyPair();
        X500Name name = new X500NameBuilder(BCStyle.INSTANCE).addRDN(BCStyle.CN, owner).build();
        long now = System.currentTimeMillis();
        Certificate cert = new JcaX509CertificateConverter().getCertificate(
            new JcaX509v3CertificateBuilder(name, BigInteger.valueOf(now), new Date(now - 86400000L),
                new Date(now + 10950L * 86400000L), name, pair.getPublic())
                .build(new JcaContentSignerBuilder("SHA256withRSA").build(pair.getPrivate())));
        KeyStore store = KeyStore.getInstance("PKCS12", new BouncyCastleProvider());
        store.load(null, null);
        store.setKeyEntry(alias, pair.getPrivate(), password, new Certificate[] {cert});
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        store.store(out, password);
        return out.toByteArray();
    }

    public static byte[] seal(byte[] message, byte[] recipient) {
        X25519PrivateKeyParameters secret = new X25519PrivateKeyParameters(new SecureRandom());
        byte[] ephemeral = secret.generatePublicKey().getEncoded();
        byte[] shared = new byte[32];
        secret.generateSecret(new X25519PublicKeyParameters(recipient, 0), shared, 0);

        Blake2bDigest digest = new Blake2bDigest(192);
        digest.update(ephemeral, 0, 32);
        digest.update(recipient, 0, 32);
        byte[] nonce = new byte[24];
        digest.doFinal(nonce, 0);

        XSalsa20Engine cipher = new XSalsa20Engine();
        cipher.init(true, new ParametersWithIV(new KeyParameter(hsalsa(shared)), nonce));
        byte[] macKey = new byte[32];
        cipher.processBytes(new byte[32], 0, 32, macKey, 0);
        byte[] encrypted = new byte[message.length];
        cipher.processBytes(message, 0, message.length, encrypted, 0);

        Poly1305 mac = new Poly1305();
        mac.init(new KeyParameter(macKey));
        mac.update(encrypted, 0, encrypted.length);
        byte[] result = new byte[48 + message.length];
        System.arraycopy(ephemeral, 0, result, 0, 32);
        mac.doFinal(result, 32);
        System.arraycopy(encrypted, 0, result, 48, encrypted.length);
        return result;
    }

    /** HSalsa20 with an all-zero input block. */
    private static byte[] hsalsa(byte[] key) {
        ByteBuffer k = ByteBuffer.wrap(key).order(ByteOrder.LITTLE_ENDIAN);
        int[] x = new int[16];
        x[0] = 0x61707865; x[5] = 0x3320646e; x[10] = 0x79622d32; x[15] = 0x6b206574;
        for (int i = 0; i < 4; i++) {
            x[1 + i] = k.getInt(i * 4);
            x[11 + i] = k.getInt(16 + i * 4);
        }
        int[][] quarters = {{0, 4, 8, 12}, {5, 9, 13, 1}, {10, 14, 2, 6}, {15, 3, 7, 11},
            {0, 1, 2, 3}, {5, 6, 7, 4}, {10, 11, 8, 9}, {15, 12, 13, 14}};
        for (int round = 0; round < 10; round++) {
            for (int[] q : quarters) {
                x[q[1]] ^= Integer.rotateLeft(x[q[0]] + x[q[3]], 7);
                x[q[2]] ^= Integer.rotateLeft(x[q[1]] + x[q[0]], 9);
                x[q[3]] ^= Integer.rotateLeft(x[q[2]] + x[q[1]], 13);
                x[q[0]] ^= Integer.rotateLeft(x[q[3]] + x[q[2]], 18);
            }
        }
        ByteBuffer out = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN);
        for (int i : new int[] {0, 5, 10, 15, 6, 7, 8, 9}) out.putInt(x[i]);
        return out.array();
    }
}
