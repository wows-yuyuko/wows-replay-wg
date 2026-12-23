package com.shinoaki.wowsreplay.core;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.util.Random;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ReplayFileInflateTest {

    private static byte[] deflate(byte[] raw) throws Exception {
        var out = new ByteArrayOutputStream();
        var deflater = new Deflater(Deflater.BEST_SPEED);
        try (var d = new DeflaterOutputStream(out, deflater)) {
            d.write(raw);
        } finally {
            deflater.end();
        }
        return out.toByteArray();
    }

    @Test
    void outputDoesNotDependOnTheDeclaredSize() throws Exception {
        byte[] raw = new byte[300_000];
        new Random(1).nextBytes(raw);
        byte[] zeros = new byte[300_000];
        for (int declared : new int[]{raw.length, 0, 1, -1, Integer.MAX_VALUE}) {
            assertArrayEquals(raw, ReplayFile.inflateZlib(deflate(raw), declared));
            assertArrayEquals(zeros, ReplayFile.inflateZlib(deflate(zeros), declared));
        }
        assertEquals(0, ReplayFile.inflateZlib(deflate(new byte[0]), 0).length);
    }

    @Test
    void hugeDeclaredSizeDoesNotAllocateThatMuch() {
        byte[] tiny = new byte[64];
        long before = allocated();
        assertThrows(DataFormatException.class, () -> ReplayFile.inflateZlib(tiny, 2_000_000_000));
        long used = allocated() - before;
        assertEquals(true, used < 1_000_000, "allocated " + used);
    }

    @Test
    void exactLimitIsAcceptedAndOneByteMoreIsRejected() throws Exception {
        int max = ReplayFile.MAX_PACKET_DATA_BYTES;
        assertEquals(max, ReplayFile.inflateZlib(deflate(new byte[max]), max).length);
        byte[] bomb = deflate(new byte[max + 1]);
        assertThrows(DataFormatException.class, () -> ReplayFile.inflateZlib(bomb, 100));
    }

    @Test
    void truncatedStreamIsRejected() throws Exception {
        byte[] whole = deflate(new byte[100_000]);
        assertThrows(DataFormatException.class, () -> ReplayFile.inflateZlib(java.util.Arrays.copyOf(whole, whole.length / 2), 100_000));
    }

    private static long allocated() {
        return ((com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean()).getCurrentThreadAllocatedBytes();
    }
}
