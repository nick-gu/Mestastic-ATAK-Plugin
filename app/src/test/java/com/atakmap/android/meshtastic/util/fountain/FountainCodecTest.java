package com.atakmap.android.meshtastic.util.fountain;

import static org.assertj.core.api.Assertions.assertThat;

import com.atakmap.coremap.log.Log;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.Arrays;
import java.util.List;
import java.util.Random;

/**
 * Tests for {@link FountainCodec} covering encode/decode round-trips,
 * source-block splitting, degree sampling, and edge cases.
 */
class FountainCodecTest {

    private static final int BLOCK_SIZE = 50;

    private MockedStatic<Log> logMock;
    private FountainCodec codec;

    @BeforeEach
    void setUp() {
        logMock = Mockito.mockStatic(Log.class);
        codec = new FountainCodec(BLOCK_SIZE);
    }

    @AfterEach
    void tearDown() {
        logMock.close();
    }

    // ── source block count ──────────────────────────────────────

    @Test
    void getSourceBlockCountExactMultiple() {
        // 200 bytes / 50 block size = 4 blocks
        assertThat(codec.getSourceBlockCount(200)).isEqualTo(4);
    }

    @Test
    void getSourceBlockCountWithRemainder() {
        // 201 bytes / 50 = 4.02 -> ceil = 5
        assertThat(codec.getSourceBlockCount(201)).isEqualTo(5);
    }

    @Test
    void getSourceBlockCountSingleByte() {
        assertThat(codec.getSourceBlockCount(1)).isEqualTo(1);
    }

    @Test
    void getSourceBlockCountExactlyOneBlock() {
        assertThat(codec.getSourceBlockCount(BLOCK_SIZE)).isEqualTo(1);
    }

    // ── recommended block count ─────────────────────────────────

    @Test
    void getRecommendedBlockCountWithOverhead() {
        // 200 bytes -> K=4, overhead=0.5 -> ceil(4*1.5) = 6
        assertThat(codec.getRecommendedBlockCount(200, 0.5)).isEqualTo(6);
    }

    @Test
    void getRecommendedBlockCountZeroOverhead() {
        // 200 bytes -> K=4, overhead=0.0 -> 4
        assertThat(codec.getRecommendedBlockCount(200, 0.0)).isEqualTo(4);
    }

    // ── encode / decode round-trip ──────────────────────────────

    @Test
    void roundTripSmallData() {
        byte[] data = "Hello, Fountain!".getBytes();
        int transferId = 12345;
        int K = codec.getSourceBlockCount(data.length);
        // Send 2x K blocks for reliable decoding
        int numBlocks = K * 2 + 5;

        List<FountainCodec.EncodedBlock> encoded = codec.encode(data, numBlocks, transferId);
        assertThat(encoded).hasSize(numBlocks);

        byte[] decoded = codec.decode(encoded);
        assertThat(decoded).isEqualTo(data);
    }

    @Test
    void roundTripExactBlockSizeData() {
        byte[] data = new byte[BLOCK_SIZE];
        Arrays.fill(data, (byte) 0xAB);
        int transferId = 99;
        int numBlocks = 10;

        List<FountainCodec.EncodedBlock> encoded = codec.encode(data, numBlocks, transferId);
        byte[] decoded = codec.decode(encoded);
        assertThat(decoded).isEqualTo(data);
    }

    @Test
    void roundTripMultipleBlockData() {
        byte[] data = new byte[BLOCK_SIZE * 3 + 17]; // non-aligned
        new Random(42).nextBytes(data);
        int transferId = 777;
        int K = codec.getSourceBlockCount(data.length);
        int numBlocks = K * 3;

        List<FountainCodec.EncodedBlock> encoded = codec.encode(data, numBlocks, transferId);
        byte[] decoded = codec.decode(encoded);
        assertThat(decoded).isEqualTo(data);
    }

    @Test
    void roundTripLargeData() {
        byte[] data = new byte[5000];
        new Random(123).nextBytes(data);
        int transferId = 42;
        int K = codec.getSourceBlockCount(data.length);
        int numBlocks = (int) Math.ceil(K * 2.0);

        List<FountainCodec.EncodedBlock> encoded = codec.encode(data, numBlocks, transferId);
        byte[] decoded = codec.decode(encoded);
        assertThat(decoded).isEqualTo(data);
    }

    // ── decode with redundant blocks (fountain property) ────────

    @Test
    void decodeSucceedsWithRedundantBlocks() {
        byte[] data = "redundancy test".getBytes();
        int transferId = 1;
        int K = codec.getSourceBlockCount(data.length);
        // Send many more blocks than K
        int numBlocks = K * 5 + 10;

        List<FountainCodec.EncodedBlock> encoded = codec.encode(data, numBlocks, transferId);
        byte[] decoded = codec.decode(encoded);
        assertThat(decoded).isEqualTo(data);
    }

    // ── decode with empty list ──────────────────────────────────

    @Test
    void decodeEmptyBlockListReturnsNull() {
        List<FountainCodec.EncodedBlock> empty = List.of();
        assertThat(codec.decode(empty)).isNull();
    }

    // ── isLikelyDecodable ───────────────────────────────────────

    @Test
    void isLikelyDecodableReturnsFalseForEmptyList() {
        assertThat(codec.isLikelyDecodable(List.of())).isFalse();
    }

    @Test
    void isLikelyDecodableReturnsTrueWithEnoughBlocks() {
        byte[] data = new byte[BLOCK_SIZE * 3];
        int transferId = 5;
        int K = codec.getSourceBlockCount(data.length); // 3
        // Encode at least K blocks
        List<FountainCodec.EncodedBlock> blocks = codec.encode(data, K + 2, transferId);
        assertThat(codec.isLikelyDecodable(blocks)).isTrue();
    }

    @Test
    void isLikelyDecodableReturnsFalseWithTooFewBlocks() {
        byte[] data = new byte[BLOCK_SIZE * 5];
        int transferId = 6;
        int K = codec.getSourceBlockCount(data.length); // 5
        // Encode fewer than K blocks
        List<FountainCodec.EncodedBlock> blocks = codec.encode(data, K - 1, transferId);
        assertThat(codec.isLikelyDecodable(blocks)).isFalse();
    }

    // ── encoded block properties ────────────────────────────────

    @Test
    void encodedBlocksHaveCorrectMetadata() {
        byte[] data = new byte[BLOCK_SIZE * 2 + 10];
        int transferId = 100;
        int K = codec.getSourceBlockCount(data.length);

        List<FountainCodec.EncodedBlock> blocks = codec.encode(data, 5, transferId);
        for (FountainCodec.EncodedBlock block : blocks) {
            assertThat(block.sourceBlockCount).isEqualTo(K);
            assertThat(block.totalLength).isEqualTo(data.length);
            assertThat(block.payload).hasSize(BLOCK_SIZE);
            assertThat(block.sourceIndices).isNotEmpty();
            // All indices must be in range [0, K)
            for (int idx : block.sourceIndices) {
                assertThat(idx).isGreaterThanOrEqualTo(0);
                assertThat(idx).isLessThan(K);
            }
        }
    }

    @Test
    void firstEncodedBlockHasDegreeOne() {
        byte[] data = new byte[BLOCK_SIZE * 4];
        int transferId = 200;

        List<FountainCodec.EncodedBlock> blocks = codec.encode(data, 5, transferId);
        // First block is forced to degree 1
        assertThat(blocks.get(0).sourceIndices).hasSize(1);
    }

    // ── deterministic encoding ──────────────────────────────────

    @Test
    void sameDataAndTransferIdProduceSameEncodedBlocks() {
        byte[] data = "deterministic".getBytes();
        int transferId = 42;
        int numBlocks = 10;

        List<FountainCodec.EncodedBlock> enc1 = codec.encode(data, numBlocks, transferId);
        List<FountainCodec.EncodedBlock> enc2 = codec.encode(data, numBlocks, transferId);

        assertThat(enc1).hasSameSizeAs(enc2);
        for (int i = 0; i < enc1.size(); i++) {
            assertThat(enc1.get(i).seed).isEqualTo(enc2.get(i).seed);
            assertThat(enc1.get(i).payload).isEqualTo(enc2.get(i).payload);
            assertThat(enc1.get(i).sourceIndices).isEqualTo(enc2.get(i).sourceIndices);
        }
    }

    // ── encodeBlock (single block on demand) ────────────────────

    @Test
    void encodeBlockProducesValidBlock() {
        byte[] data = new byte[BLOCK_SIZE * 3];
        new Random(1).nextBytes(data);
        int seed = 9999;
        int transferId = 50;

        FountainCodec.EncodedBlock block = codec.encodeBlock(data, seed, transferId);
        assertThat(block).isNotNull();
        assertThat(block.payload).hasSize(BLOCK_SIZE);
        assertThat(block.sourceBlockCount).isEqualTo(codec.getSourceBlockCount(data.length));
        assertThat(block.totalLength).isEqualTo(data.length);
    }

    // ── regenerateIndices ───────────────────────────────────────

    @Test
    void regenerateIndicesLegacyReturnsValidIndices() {
        int K = 10;
        int seed = 42;
        int[] indices = codec.regenerateIndices(seed, K);
        assertThat(indices).isNotEmpty();
        for (int idx : indices) {
            assertThat(idx).isGreaterThanOrEqualTo(0);
            assertThat(idx).isLessThan(K);
        }
    }

    @Test
    void regenerateIndicesWithTransferIdReturnsValidIndices() {
        int K = 10;
        int seed = 42;
        int transferId = 100;
        int[] indices = codec.regenerateIndices(seed, K, transferId);
        assertThat(indices).isNotEmpty();
        for (int idx : indices) {
            assertThat(idx).isGreaterThanOrEqualTo(0);
            assertThat(idx).isLessThan(K);
        }
    }

    @Test
    void regenerateIndicesIsDeterministic() {
        int K = 8;
        int seed = 55;
        int[] a = codec.regenerateIndices(seed, K);
        int[] b = codec.regenerateIndices(seed, K);
        assertThat(a).isEqualTo(b);
    }

    // ── custom constructor parameters ───────────────────────────

    @Test
    void customParameterCodecStillRoundTrips() {
        FountainCodec custom = new FountainCodec(32, 0.03, 0.05);
        byte[] data = "custom params".getBytes();
        int transferId = 1;
        int K = custom.getSourceBlockCount(data.length);
        int numBlocks = K * 3 + 5;

        List<FountainCodec.EncodedBlock> encoded = custom.encode(data, numBlocks, transferId);
        byte[] decoded = custom.decode(encoded);
        assertThat(decoded).isEqualTo(data);
    }

    // ── single-byte data ────────────────────────────────────────

    @Test
    void roundTripSingleByteData() {
        byte[] data = new byte[] { 0x42 };
        int transferId = 7;
        int K = codec.getSourceBlockCount(data.length); // 1
        int numBlocks = 5;

        List<FountainCodec.EncodedBlock> encoded = codec.encode(data, numBlocks, transferId);
        byte[] decoded = codec.decode(encoded);
        assertThat(decoded).isEqualTo(data);
    }
}
