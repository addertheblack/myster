package com.myster.net.stream.client.msdownload;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mockStatic;

import java.net.InetAddress;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.myster.application.MysterGlobals;
import com.myster.hash.FileHash;
import com.myster.hash.SimpleFileHash;
import com.myster.net.MysterAddress;
import com.myster.type.MysterType;

class TestMSPartialFile {
    @Test
    void savedSourceCanBeReopenedWithItsOriginalPort(@TempDir Path directory) throws Exception {
        var sources = Map.of("192.0.2.4", new MysterAddress(InetAddress.ofLiteral("192.0.2.4")),
                "2001:db8::1", new MysterAddress(InetAddress.ofLiteral("2001:db8::1")),
                "[2001:db8::1]:7000", new MysterAddress(InetAddress.ofLiteral("2001:db8::1"), 7000));
        var hashes = new FileHash[] { SimpleFileHash.buildFromHexString("md5", "00".repeat(16)) };
        try (var globals = mockStatic(MysterGlobals.class)) {
            globals.when(MysterGlobals::getPrivateDataPath).thenReturn(directory.toFile());
            int index = 0;
            for (var source : sources.entrySet()) {
                String filename = "payload-" + index++;
                try (var partial = MSPartialFile.create(source.getValue(), filename, directory.toFile(),
                        new MysterType(new byte[16]), 1, hashes, 12)) {
                    assertEquals(source.getKey(), partial.getServerAddress());
                }
                var mask = MultiSourceUtils.getIncomingDirectory().toPath().resolve(filename + ".p");
                try (var restored = MSPartialFile.recreate(mask.toFile())) {
                    assertEquals(source.getKey(), restored.getServerAddress());
                    assertEquals(source.getValue(), MysterAddress.createMysterAddress(restored.getServerAddress()));
                }
            }
        }
    }
}
