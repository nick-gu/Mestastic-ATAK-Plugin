package com.atakmap.android.meshtastic.util;

import static org.assertj.core.api.Assertions.assertThat;

import com.atakmap.coremap.log.Log;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

/**
 * Tests for {@link CryptoUtils} covering AES-256-GCM encrypt/decrypt
 * and the {@code isEncrypted} marker check.
 */
class CryptoUtilsTest {

    private MockedStatic<Log> logMock;

    @BeforeEach
    void setUp() {
        logMock = Mockito.mockStatic(Log.class);
    }

    @AfterEach
    void tearDown() {
        logMock.close();
    }

    // ── round-trip ──────────────────────────────────────────────

    @Test
    void encryptThenDecryptReturnsOriginal() {
        byte[] plaintext = "Hello, Meshtastic!".getBytes();
        String psk = "my-secret-psk";

        byte[] encrypted = CryptoUtils.encrypt(plaintext, psk);
        assertThat(encrypted).isNotNull();

        byte[] decrypted = CryptoUtils.decrypt(encrypted, psk);
        assertThat(decrypted).isEqualTo(plaintext);
    }

    @Test
    void roundTripWithEmptyPlaintext() {
        byte[] plaintext = new byte[0];
        String psk = "key123";

        byte[] encrypted = CryptoUtils.encrypt(plaintext, psk);
        assertThat(encrypted).isNotNull();

        byte[] decrypted = CryptoUtils.decrypt(encrypted, psk);
        assertThat(decrypted).isNotNull();
        assertThat(decrypted).isEqualTo(plaintext);
    }

    @Test
    void roundTripWithLargePayload() {
        byte[] plaintext = new byte[10_000];
        for (int i = 0; i < plaintext.length; i++) {
            plaintext[i] = (byte) (i & 0xFF);
        }
        String psk = "large-payload-key";

        byte[] encrypted = CryptoUtils.encrypt(plaintext, psk);
        assertThat(encrypted).isNotNull();

        byte[] decrypted = CryptoUtils.decrypt(encrypted, psk);
        assertThat(decrypted).isEqualTo(plaintext);
    }

    // ── wrong key ───────────────────────────────────────────────

    @Test
    void decryptWithDifferentKeyReturnsNull() {
        byte[] plaintext = "secret data".getBytes();
        byte[] encrypted = CryptoUtils.encrypt(plaintext, "key-A");
        assertThat(encrypted).isNotNull();

        byte[] decrypted = CryptoUtils.decrypt(encrypted, "key-B");
        assertThat(decrypted).isNull();
    }

    // ── isEncrypted ─────────────────────────────────────────────

    @Test
    void isEncryptedReturnsTrueForEncryptedData() {
        byte[] encrypted = CryptoUtils.encrypt("test".getBytes(), "psk");
        assertThat(encrypted).isNotNull();
        assertThat(CryptoUtils.isEncrypted(encrypted)).isTrue();
    }

    @Test
    void isEncryptedReturnsFalseForPlainBytes() {
        byte[] plain = "just plain text".getBytes();
        assertThat(CryptoUtils.isEncrypted(plain)).isFalse();
    }

    @Test
    void isEncryptedReturnsFalseForNull() {
        assertThat(CryptoUtils.isEncrypted(null)).isFalse();
    }

    @Test
    void isEncryptedReturnsFalseForEmptyArray() {
        assertThat(CryptoUtils.isEncrypted(new byte[0])).isFalse();
    }

    @Test
    void isEncryptedReturnsTrueWhenFirstByteIsMarker() {
        byte[] data = new byte[] { Constants.ENCRYPTED_MESSAGE_MARKER, 0x01, 0x02 };
        assertThat(CryptoUtils.isEncrypted(data)).isTrue();
    }

    @Test
    void isEncryptedReturnsFalseWhenFirstByteIsNotMarker() {
        byte[] data = new byte[] { 0x00, 0x01, 0x02 };
        assertThat(CryptoUtils.isEncrypted(data)).isFalse();
    }

    // ── null / empty inputs ─────────────────────────────────────

    @Test
    void encryptWithNullPlaintextReturnsNull() {
        assertThat(CryptoUtils.encrypt(null, "psk")).isNull();
    }

    @Test
    void encryptWithNullPskReturnsNull() {
        assertThat(CryptoUtils.encrypt("data".getBytes(), null)).isNull();
    }

    @Test
    void encryptWithEmptyPskReturnsNull() {
        assertThat(CryptoUtils.encrypt("data".getBytes(), "")).isNull();
    }

    @Test
    void decryptWithNullDataReturnsNull() {
        assertThat(CryptoUtils.decrypt(null, "psk")).isNull();
    }

    @Test
    void decryptWithNullPskReturnsNull() {
        byte[] encrypted = CryptoUtils.encrypt("data".getBytes(), "psk");
        assertThat(CryptoUtils.decrypt(encrypted, null)).isNull();
    }

    @Test
    void decryptWithEmptyPskReturnsNull() {
        byte[] encrypted = CryptoUtils.encrypt("data".getBytes(), "psk");
        assertThat(CryptoUtils.decrypt(encrypted, "")).isNull();
    }

    // ── decrypt non-encrypted / malformed data ──────────────────

    @Test
    void decryptPlainBytesReturnsNull() {
        byte[] plain = "not encrypted at all".getBytes();
        assertThat(CryptoUtils.decrypt(plain, "psk")).isNull();
    }

    @Test
    void decryptTooShortDataReturnsNull() {
        // Minimum is marker(1) + IV(12) + tag(16) = 29 bytes
        byte[] tooShort = new byte[] { Constants.ENCRYPTED_MESSAGE_MARKER, 0x01, 0x02 };
        assertThat(CryptoUtils.decrypt(tooShort, "psk")).isNull();
    }

    @Test
    void decryptDataWithWrongMarkerReturnsNull() {
        // Correct length but wrong marker byte
        byte[] data = new byte[30];
        data[0] = 0x00; // not the marker
        assertThat(CryptoUtils.decrypt(data, "psk")).isNull();
    }

    // ── encrypted output structure ──────────────────────────────

    @Test
    void encryptedOutputStartsWithMarkerByte() {
        byte[] encrypted = CryptoUtils.encrypt("test".getBytes(), "psk");
        assertThat(encrypted).isNotNull();
        assertThat(encrypted[0]).isEqualTo(Constants.ENCRYPTED_MESSAGE_MARKER);
    }

    @Test
    void encryptedOutputIsLargerThanPlaintext() {
        byte[] plaintext = "test".getBytes();
        byte[] encrypted = CryptoUtils.encrypt(plaintext, "psk");
        assertThat(encrypted).isNotNull();
        // marker(1) + IV(12) + ciphertext(>=plaintext) + tag(16)
        assertThat(encrypted.length).isGreaterThan(plaintext.length + 1 + 12 + 16 - 1);
    }

    @Test
    void twoEncryptionsOfSameDataProduceDifferentCiphertexts() {
        byte[] plaintext = "same data".getBytes();
        String psk = "same-key";

        byte[] enc1 = CryptoUtils.encrypt(plaintext, psk);
        byte[] enc2 = CryptoUtils.encrypt(plaintext, psk);

        assertThat(enc1).isNotNull();
        assertThat(enc2).isNotNull();
        // Random IV means ciphertexts differ
        assertThat(enc1).isNotEqualTo(enc2);

        // But both decrypt to same plaintext
        assertThat(CryptoUtils.decrypt(enc1, psk)).isEqualTo(plaintext);
        assertThat(CryptoUtils.decrypt(enc2, psk)).isEqualTo(plaintext);
    }
}
