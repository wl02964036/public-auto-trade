package com.autotrade.push;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.Signature;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;

/** 加密結果用瀏覽器那一端的做法解回來；VAPID 簽章用公鑰驗證（另外也跟 Node http_ece、Python cryptography 交叉驗證過） */
class WebPushCryptoTests {

    /** 瀏覽器端解密（RFC 8291） */
    private static byte[] decrypt(byte[] body, KeyPair ua, byte[] auth) throws Exception {
        ByteBuffer b = ByteBuffer.wrap(body);
        byte[] salt = new byte[16];
        b.get(salt);
        assertThat(b.getInt()).isEqualTo(4096);
        byte[] asPublic = new byte[b.get()];
        b.get(asPublic);
        byte[] ct = new byte[b.remaining()];
        b.get(ct);
        KeyAgreement ka = KeyAgreement.getInstance("ECDH");
        ka.init(ua.getPrivate());
        ka.doPhase(WebPushCrypto.publicKey(asPublic), true);
        byte[] uaPublic = WebPushCrypto.encode((ECPublicKey) ua.getPublic());
        byte[] ikm = WebPushCrypto.hmac(WebPushCrypto.hmac(auth, ka.generateSecret()),
                WebPushCrypto.concat("WebPush: info\0".getBytes(StandardCharsets.US_ASCII), uaPublic, asPublic,
                        new byte[] { 1 }));
        byte[] prk = WebPushCrypto.hmac(salt, ikm);
        byte[] cek = Arrays.copyOf(WebPushCrypto.hmac(prk, WebPushCrypto.concat(
                "Content-Encoding: aes128gcm\0".getBytes(StandardCharsets.US_ASCII), new byte[] { 1 })), 16);
        byte[] nonce = Arrays.copyOf(WebPushCrypto.hmac(prk, WebPushCrypto.concat(
                "Content-Encoding: nonce\0".getBytes(StandardCharsets.US_ASCII), new byte[] { 1 })), 12);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(cek, "AES"), new GCMParameterSpec(128, nonce));
        byte[] plain = c.doFinal(ct);
        assertThat(plain[plain.length - 1]).isEqualTo((byte) 2);
        return Arrays.copyOf(plain, plain.length - 1);
    }

    @Test
    void encryptedPayloadDecryptsOnTheBrowserSide() throws Exception {
        KeyPair ua = WebPushCrypto.generate();
        byte[] auth = WebPushCrypto.randomBytes(16);
        byte[] msg = "{\"notification\":{\"title\":\"AI 盤後報告\"}}".getBytes(StandardCharsets.UTF_8);
        byte[] body = WebPushCrypto.encrypt(msg, WebPushCrypto.encode((ECPublicKey) ua.getPublic()), auth);
        assertThat(new String(decrypt(body, ua, auth), StandardCharsets.UTF_8)).contains("AI 盤後報告");
    }

    @Test
    void keysSurviveEncoding() throws Exception {
        KeyPair k = WebPushCrypto.generate();
        String priv = WebPushCrypto.b64(WebPushCrypto.encodePrivate((ECPrivateKey) k.getPrivate()));
        String pub = WebPushCrypto.b64(WebPushCrypto.encode((ECPublicKey) k.getPublic()));
        assertThat(WebPushCrypto.privateKey(WebPushCrypto.b64(priv)).getS())
                .isEqualTo(((ECPrivateKey) k.getPrivate()).getS());
        assertThat(WebPushCrypto.publicKey(WebPushCrypto.b64(pub)).getW()).isEqualTo(((ECPublicKey) k.getPublic()).getW());
    }

    @Test
    void vapidTokenIsSignedForTheEndpointOrigin() throws Exception {
        KeyPair k = WebPushCrypto.generate();
        byte[] pub = WebPushCrypto.encode((ECPublicKey) k.getPublic());
        String h = WebPushCrypto.vapidAuthorization("https://fcm.googleapis.com/fcm/send/abc", "mailto:a@b.c",
                (ECPrivateKey) k.getPrivate(), pub, 1_700_000_000L);
        assertThat(h).startsWith("vapid t=").endsWith(", k=" + WebPushCrypto.b64(pub));
        String jwt = h.substring("vapid t=".length(), h.indexOf(','));
        String[] parts = jwt.split("\\.");
        assertThat(new String(WebPushCrypto.b64(parts[1]), StandardCharsets.UTF_8))
                .contains("\"aud\":\"https://fcm.googleapis.com\"").contains("\"exp\":1700043200");
        byte[] raw = WebPushCrypto.b64(parts[2]);
        assertThat(raw).hasSize(64);
        Signature s = Signature.getInstance("SHA256withECDSAinP1363Format");
        s.initVerify(k.getPublic());
        s.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
        assertThat(s.verify(raw)).isTrue();
        assertThat(new BigInteger(1, Arrays.copyOf(raw, 32)).signum()).isPositive();
    }
}
