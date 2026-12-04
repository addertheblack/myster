package com.myster.bandwidth;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mockStatic;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Collection;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;


class TestThrottledStreams {
    @Test
    void bulkOutputUsesTheRequestedSliceAndAccountsForItsLength() throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var accounting = mockStatic(BandwidthManager.class);
             var output = new ThrottledOutputStream(bytes)) {
            byte[] source = {0, 1, 2, 3, 4, 5};
            output.write(source, 2, 3);
            output.write(source, source.length, 0);
            assertArrayEquals(new byte[] {2, 3, 4}, bytes.toByteArray());
            accounting.verify(() -> BandwidthManager.requestBytesOutgoing(3));
            accounting.verifyNoMoreInteractions();
            assertThrows(IndexOutOfBoundsException.class, () -> output.write(source, 4, 3));
        }
    }

    @Test
    @Timeout(5)
    void interruptedBandwidthWaitReleasesItsAccountingEntry() throws Exception {
        var bandwidth = new BandwidthImpl();
        bandwidth.setRate(1);
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            workers.submit(() -> {
                Thread.currentThread().interrupt();
                assertThrows(IOException.class, () -> bandwidth.requestBytes(100_000));
                assertTrue(Thread.currentThread().isInterrupted());
            }).get(3, TimeUnit.SECONDS);
        }
        var transfers = BandwidthImpl.class.getDeclaredField("transfers");
        transfers.setAccessible(true);
        assertEquals(0, ((Collection<?>) transfers.get(bandwidth)).size());
    }
}
