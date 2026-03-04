package com.atakmap.android.meshtastic.util.fountain;

import static org.assertj.core.api.Assertions.assertThat;

import com.atakmap.coremap.log.Log;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Tests for {@link FountainPacket} covering DataBlock / AckPacket
 * serialization round-trips, magic-byte detection, hash computation,
 * and transfer-ID generation.
 */
class FountainPacketTest {

    private MockedStatic<Log> logMock;

    @BeforeEach
    void setUp() {
        logMock = Mockito.mockStatic(Log.class);
    }

    @AfterEach
    void tearDown() {
        logMock.close();
    }

    // ════════════════════════════════════════════════════════════
    //  DataBlock round-trip
    // ════════════════════════════════════════════════════════════

    @Test
    void dataBlockRoundTrip() {
        byte[] payload = new byte[] { 1, 2, 3, 4, 5 };
        FountainPacket.DataBlock original =
                new FountainPacket.DataBlock(0xABCDEF, 0x1234, 10, 5000, payload);

        byte[] bytes = original.toBytes();
        FountainPacket.DataBlock restored = FountainPacket.DataBlock.fromBytes(bytes);

        assertThat(restored).isNotNull();
        // transferId is masked to 24 bits
        assertThat(restored.transferId).isEqualTo(0xABCDEF & 0xFFFFFF);
        assertThat(restored.seed).isEqualTo(0x1234);
        assertThat(restored.sourceBlockCount).isEqualTo(10);
        assertThat(restored.totalLength).isEqualTo(5000);
        assertThat(restored.payload).isEqualTo(payload);
    }

    @Test
    void dataBlockRoundTripWithEmptyPayload() {
        byte[] payload = new byte[0];
        FountainPacket.DataBlock original =
                new FountainPacket.DataBlock(1, 2, 3, 100, payload);

        byte[] bytes = original.toBytes();
        FountainPacket.DataBlock restored = FountainPacket.DataBlock.fromBytes(bytes);

        assertThat(restored).isNotNull();
        assertThat(restored.transferId).isEqualTo(1);
        assertThat(restored.payload).isEmpty();
    }

    @Test
    void dataBlockRoundTripWithMaxPayload() {
        byte[] payload = new byte[FountainPacket.MAX_PAYLOAD_SIZE];
        Arrays.fill(payload, (byte) 0xFF);
        FountainPacket.DataBlock original =
                new FountainPacket.DataBlock(0xFFFFFF, 0xFFFF, 255, 0xFFFF, payload);

        byte[] bytes = original.toBytes();
        FountainPacket.DataBlock restored = FountainPacket.DataBlock.fromBytes(bytes);

        assertThat(restored).isNotNull();
        assertThat(restored.transferId).isEqualTo(0xFFFFFF);
        assertThat(restored.seed).isEqualTo(0xFFFF);
        assertThat(restored.sourceBlockCount).isEqualTo(255);
        assertThat(restored.totalLength).isEqualTo(0xFFFF);
        assertThat(restored.payload).isEqualTo(payload);
    }

    @Test
    void dataBlockFieldsMaskedToCorrectWidths() {
        // Values exceeding field widths should be masked
        FountainPacket.DataBlock block =
                new FountainPacket.DataBlock(0x1FFFFFF, 0x1FFFF, 0x1FF, 0x1FFFF, new byte[1]);

        assertThat(block.transferId).isEqualTo(0xFFFFFF);   // 24-bit mask
        assertThat(block.seed).isEqualTo(0xFFFF);            // 16-bit mask
        assertThat(block.sourceBlockCount).isEqualTo(0xFF);  // 8-bit mask
        assertThat(block.totalLength).isEqualTo(0xFFFF);     // 16-bit mask
    }

    @Test
    void dataBlockFromBytesReturnsNullForNull() {
        assertThat(FountainPacket.DataBlock.fromBytes(null)).isNull();
    }

    @Test
    void dataBlockFromBytesReturnsNullForTruncatedData() {
        // Less than DATA_HEADER_SIZE
        byte[] tooShort = new byte[FountainPacket.DATA_HEADER_SIZE - 1];
        assertThat(FountainPacket.DataBlock.fromBytes(tooShort)).isNull();
    }

    @Test
    void dataBlockFromBytesReturnsNullForWrongMagic() {
        byte[] data = new byte[FountainPacket.DATA_HEADER_SIZE + 5];
        data[0] = 'X';
        data[1] = 'Y';
        data[2] = 'Z';
        assertThat(FountainPacket.DataBlock.fromBytes(data)).isNull();
    }

    // ════════════════════════════════════════════════════════════
    //  AckPacket round-trip
    // ════════════════════════════════════════════════════════════

    @Test
    void ackPacketRoundTripComplete() {
        byte[] hash = new byte[] { 1, 2, 3, 4, 5, 6, 7, 8 };
        FountainPacket.AckPacket original =
                new FountainPacket.AckPacket(0x123456, FountainPacket.TYPE_COMPLETE, 10, 0, hash);

        byte[] bytes = original.toBytes();
        FountainPacket.AckPacket restored = FountainPacket.AckPacket.fromBytes(bytes);

        assertThat(restored).isNotNull();
        assertThat(restored.transferId).isEqualTo(0x123456);
        assertThat(restored.type).isEqualTo(FountainPacket.TYPE_COMPLETE);
        assertThat(restored.receivedBlocks).isEqualTo(10);
        assertThat(restored.neededBlocks).isEqualTo(0);
        assertThat(restored.dataHash).isEqualTo(hash);
        assertThat(restored.isComplete()).isTrue();
        assertThat(restored.isNeedMore()).isFalse();
    }

    @Test
    void ackPacketRoundTripNeedMore() {
        byte[] hash = new byte[8];
        FountainPacket.AckPacket original =
                new FountainPacket.AckPacket(0xABCDEF, FountainPacket.TYPE_NEED_MORE, 5, 3, hash);

        byte[] bytes = original.toBytes();
        FountainPacket.AckPacket restored = FountainPacket.AckPacket.fromBytes(bytes);

        assertThat(restored).isNotNull();
        assertThat(restored.type).isEqualTo(FountainPacket.TYPE_NEED_MORE);
        assertThat(restored.receivedBlocks).isEqualTo(5);
        assertThat(restored.neededBlocks).isEqualTo(3);
        assertThat(restored.isComplete()).isFalse();
        assertThat(restored.isNeedMore()).isTrue();
    }

    @Test
    void ackPacketWithNullHashUsesZeroBytes() {
        FountainPacket.AckPacket ack =
                new FountainPacket.AckPacket(1, FountainPacket.TYPE_COMPLETE, 0, 0, null);
        assertThat(ack.dataHash).isEqualTo(new byte[8]);
    }

    @Test
    void ackPacketHashTruncatedToEightBytes() {
        byte[] longHash = new byte[] { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12 };
        FountainPacket.AckPacket ack =
                new FountainPacket.AckPacket(1, FountainPacket.TYPE_COMPLETE, 0, 0, longHash);
        assertThat(ack.dataHash).hasSize(8);
        assertThat(ack.dataHash).isEqualTo(Arrays.copyOf(longHash, 8));
    }

    @Test
    void ackPacketFromBytesReturnsNullForNull() {
        assertThat(FountainPacket.AckPacket.fromBytes(null)).isNull();
    }

    @Test
    void ackPacketFromBytesReturnsNullForTruncatedData() {
        byte[] tooShort = new byte[FountainPacket.ACK_PACKET_SIZE - 1];
        assertThat(FountainPacket.AckPacket.fromBytes(tooShort)).isNull();
    }

    @Test
    void ackPacketFromBytesReturnsNullForWrongMagic() {
        byte[] data = new byte[FountainPacket.ACK_PACKET_SIZE];
        data[0] = 0x00;
        assertThat(FountainPacket.AckPacket.fromBytes(data)).isNull();
    }

    // ════════════════════════════════════════════════════════════
    //  isFountainPacket
    // ════════════════════════════════════════════════════════════

    @Test
    void isFountainPacketReturnsTrueForDataBlock() {
        FountainPacket.DataBlock block =
                new FountainPacket.DataBlock(1, 2, 3, 100, new byte[10]);
        byte[] bytes = block.toBytes();
        assertThat(FountainPacket.isFountainPacket(bytes)).isTrue();
    }

    @Test
    void isFountainPacketReturnsTrueForAckPacket() {
        FountainPacket.AckPacket ack =
                new FountainPacket.AckPacket(1, FountainPacket.TYPE_COMPLETE, 0, 0, new byte[8]);
        byte[] bytes = ack.toBytes();
        assertThat(FountainPacket.isFountainPacket(bytes)).isTrue();
    }

    @Test
    void isFountainPacketReturnsFalseForArbitraryBytes() {
        byte[] arbitrary = "not a fountain packet".getBytes();
        assertThat(FountainPacket.isFountainPacket(arbitrary)).isFalse();
    }

    @Test
    void isFountainPacketReturnsFalseForNull() {
        assertThat(FountainPacket.isFountainPacket(null)).isFalse();
    }

    @Test
    void isFountainPacketReturnsFalseForEmpty() {
        assertThat(FountainPacket.isFountainPacket(new byte[0])).isFalse();
    }

    @Test
    void isFountainPacketReturnsFalseForTooShort() {
        // Only 2 bytes, need at least 3 for magic
        assertThat(FountainPacket.isFountainPacket(new byte[] { 'F', 'T' })).isFalse();
    }

    @Test
    void isFountainPacketReturnsTrueForExactMagicBytes() {
        assertThat(FountainPacket.isFountainPacket(new byte[] { 'F', 'T', 'N' })).isTrue();
    }

    // ════════════════════════════════════════════════════════════
    //  getPacketType
    // ════════════════════════════════════════════════════════════

    @Test
    void getPacketTypeReturnsDataForDataBlock() {
        FountainPacket.DataBlock block =
                new FountainPacket.DataBlock(1, 2, 3, 100, new byte[10]);
        byte[] bytes = block.toBytes();
        assertThat(FountainPacket.getPacketType(bytes)).isEqualTo(FountainPacket.TYPE_DATA);
    }

    @Test
    void getPacketTypeReturnsCompleteForCompleteAck() {
        FountainPacket.AckPacket ack =
                new FountainPacket.AckPacket(1, FountainPacket.TYPE_COMPLETE, 0, 0, new byte[8]);
        byte[] bytes = ack.toBytes();
        assertThat(FountainPacket.getPacketType(bytes)).isEqualTo(FountainPacket.TYPE_COMPLETE);
    }

    @Test
    void getPacketTypeReturnsNeedMoreForNeedMoreAck() {
        FountainPacket.AckPacket ack =
                new FountainPacket.AckPacket(1, FountainPacket.TYPE_NEED_MORE, 5, 3, new byte[8]);
        byte[] bytes = ack.toBytes();
        assertThat(FountainPacket.getPacketType(bytes)).isEqualTo(FountainPacket.TYPE_NEED_MORE);
    }

    @Test
    void getPacketTypeReturnsZeroForNonFountainData() {
        assertThat(FountainPacket.getPacketType("random".getBytes())).isEqualTo((byte) 0);
    }

    @Test
    void getPacketTypeReturnsZeroForNull() {
        assertThat(FountainPacket.getPacketType(null)).isEqualTo((byte) 0);
    }

    @Test
    void getPacketTypeReturnsZeroForTooShortFountainPacket() {
        // Has magic but too short (< 7 bytes)
        byte[] data = new byte[] { 'F', 'T', 'N', 0x01, 0x02 };
        assertThat(FountainPacket.getPacketType(data)).isEqualTo((byte) 0);
    }

    // ════════════════════════════════════════════════════════════
    //  computeHash
    // ════════════════════════════════════════════════════════════

    @Test
    void computeHashReturnsEightBytes() {
        byte[] hash = FountainPacket.computeHash("test data".getBytes());
        assertThat(hash).hasSize(8);
    }

    @Test
    void computeHashIsConsistentForSameInput() {
        byte[] data = "consistency check".getBytes();
        byte[] hash1 = FountainPacket.computeHash(data);
        byte[] hash2 = FountainPacket.computeHash(data);
        assertThat(hash1).isEqualTo(hash2);
    }

    @Test
    void computeHashDiffersForDifferentInputs() {
        byte[] hash1 = FountainPacket.computeHash("input A".getBytes());
        byte[] hash2 = FountainPacket.computeHash("input B".getBytes());
        assertThat(hash1).isNotEqualTo(hash2);
    }

    @Test
    void computeHashHandlesSingleByte() {
        byte[] hash = FountainPacket.computeHash(new byte[] { 0x42 });
        assertThat(hash).hasSize(8);
    }

    @Test
    void computeHashHandlesEmptyArray() {
        byte[] hash = FountainPacket.computeHash(new byte[0]);
        assertThat(hash).hasSize(8);
    }

    // ════════════════════════════════════════════════════════════
    //  generateTransferId
    // ════════════════════════════════════════════════════════════

    @Test
    void generateTransferIdFitsIn24Bits() {
        for (int i = 0; i < 100; i++) {
            int id = FountainPacket.generateTransferId("node-" + i);
            assertThat(id).isGreaterThanOrEqualTo(0);
            assertThat(id).isLessThanOrEqualTo(0xFFFFFF);
        }
    }

    @Test
    void generateTransferIdWithNullNodeIdDoesNotThrow() {
        int id = FountainPacket.generateTransferId(null);
        assertThat(id).isGreaterThanOrEqualTo(0);
        assertThat(id).isLessThanOrEqualTo(0xFFFFFF);
    }

    @Test
    void generateTransferIdProducesVariousValues() {
        Set<Integer> ids = new HashSet<>();
        for (int i = 0; i < 50; i++) {
            ids.add(FountainPacket.generateTransferId("node"));
        }
        // With randomness, we should get more than 1 unique value
        assertThat(ids.size()).isGreaterThan(1);
    }

    // ════════════════════════════════════════════════════════════
    //  Serialized size sanity
    // ════════════════════════════════════════════════════════════

    @Test
    void dataBlockSerializedSizeMatchesHeaderPlusPayload() {
        byte[] payload = new byte[20];
        FountainPacket.DataBlock block = new FountainPacket.DataBlock(1, 2, 3, 100, payload);
        byte[] bytes = block.toBytes();
        assertThat(bytes.length).isEqualTo(FountainPacket.DATA_HEADER_SIZE + payload.length);
    }

    @Test
    void ackPacketSerializedSizeMatchesConstant() {
        FountainPacket.AckPacket ack =
                new FountainPacket.AckPacket(1, FountainPacket.TYPE_COMPLETE, 0, 0, new byte[8]);
        byte[] bytes = ack.toBytes();
        assertThat(bytes.length).isEqualTo(FountainPacket.ACK_PACKET_SIZE);
    }
}
