package com.myster.net.server;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.Random;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import com.myster.access.AccessList;
import com.myster.access.AccessListState;
import com.myster.access.Policy;
import com.myster.cid.ServerCid;
import com.myster.filemanager.FileTypeListManager;
import com.myster.identity.Identity;
import com.myster.net.MysterAddress;
import com.myster.net.MysterSocket;
import com.myster.net.TLSSocket;
import com.myster.net.server.transport.ChannelMysterSocket;
import com.myster.net.stream.StreamConstants;
import com.myster.net.stream.client.MysterDataInputStream;
import com.myster.net.stream.client.MysterDataOutputStream;
import com.myster.net.stream.client.StandardSuiteStream;
import com.myster.net.stream.server.MultiSourceSender;
import com.myster.net.stream.server.RequestDirThread;
import com.myster.net.stream.server.RequestSearchThread;
import com.myster.net.stream.server.transferqueue.ServerQueue;
import com.myster.net.stream.server.transferqueue.TransferQueue;
import com.myster.server.event.ServerEventDispatcher;
import com.myster.type.MysterType;

@Timeout(15)
class TestConnectionRunnable {

    @TempDir
    Path directory;

    @Test
    void recognizedCodesResetUnknownCodeLimitAndThirdConsecutiveUnknownCloses() throws Exception {
        try (var host = new Host()) {
            var worker = host.accept();
            try (var client = host.connect(false, host.clientIdentity)) {
                for (int i = 0; i < 2; i++) {
                    client.out.writeInt(999_099);
                    assertEquals(0, client.in.readUnsignedByte());
                }
                client.out.writeInt(StreamConstants.PING_SECTION_NUMBER);
                assertEquals(1, client.in.readUnsignedByte());
                for (int i = 0; i < 2; i++) {
                    client.out.writeInt(999_099);
                    assertEquals(0, client.in.readUnsignedByte());
                }
                client.out.writeInt(999_099);
                assertEquals(-1, client.in.read());
            }
            worker.get(3, TimeUnit.SECONDS);
            assertEquals(1, host.released.get());
        }
    }

    @Test
    void failedTlsUpgradeClosesWithoutAPlaintextRejection() throws Exception {
        try (var host = new Host()) {
            var worker = host.accept();
            try (var client = new Socket(host.address.getAddress(), host.address.getPort())) {
                client.setSoTimeout(3000);
                var output = new DataOutputStream(client.getOutputStream());
                output.writeInt(StreamConstants.START_TLS_SECTION_NUMBER);
                assertEquals(1, client.getInputStream().read());
                output.write(new byte[] {0, 0, 0, 0, 0});
                client.shutdownOutput();
                int next = client.getInputStream().read();
                assertTrue(next == -1 || next >= 20, "Only a TLS alert or EOF may follow accepted STLS");
            }
            worker.get(3, TimeUnit.SECONDS);
            assertEquals(1, host.released.get());
        }
    }

    @Test
    void existingClientRejectsTheWrongHostKeyOnTheEngineServer() throws Exception {
        try (var host = new Host()) {
            var worker = host.accept();
            assertThrows(IOException.class, () -> TLSSocket.createClientSocket(
                    new MysterAddress(host.address.getAddress(), host.address.getPort()),
                    host.clientIdentity, Optional.of(host.clientKey())));
            worker.get(3, TimeUnit.SECONDS);
            assertEquals(1, host.released.get());
        }
    }

    @Test
    void existingPrivateListingAndSearchUseTlsCallerIdentity() throws Exception {
        MysterType type = new MysterType(new byte[16]);
        var files = mock(FileTypeListManager.class);
        when(files.getDirList(type)).thenReturn(new String[] {"hello"});
        when(files.getDirList(type, "hel")).thenReturn(new String[] {"hello"});

        try (var host = new Host(files)) {
            var membership = mock(AccessListState.class);
            when(membership.getPolicy()).thenReturn(Policy.defaultRestrictive());
            when(membership.isMember(ServerCid.fromPublicKey(host.clientKey()))).thenReturn(true);
            var list = mock(AccessList.class);
            when(list.getState()).thenReturn(membership);
            var directory = new RequestDirThread(ignored -> Optional.of(list));
            var search = new RequestSearchThread(ignored -> Optional.of(list));
            host.sections.put(directory.getSectionNumber(), directory);
            host.sections.put(search.getSectionNumber(), search);

            var member = host.accept();
            try (var client = host.connect(true, host.clientIdentity)) {
                assertArrayEquals(new String[] {"hello"}, StandardSuiteStream.getFileList(client, type));
                assertEquals(java.util.List.of("hello"), StandardSuiteStream.getSearch(client, type, "hel"));
                disconnect(client);
            }
            member.get(3, TimeUnit.SECONDS);

            var other = host.accept();
            try (var client = host.connect(true, new Identity("other", this.directory.toFile()))) {
                assertEquals(0, StandardSuiteStream.getFileList(client, type).length);
                assertTrue(StandardSuiteStream.getSearch(client, type, "hel").isEmpty());
                disconnect(client);
            }
            other.get(3, TimeUnit.SECONDS);

            var plaintext = host.accept();
            try (var client = host.connect(false, host.clientIdentity)) {
                assertEquals(0, StandardSuiteStream.getFileList(client, type).length);
                disconnect(client);
            }
            plaintext.get(3, TimeUnit.SECONDS);

            var anonymous = host.accept();
            try (var client = host.connectWithoutCertificate()) {
                var input = new MysterDataInputStream(client.getInputStream());
                var output = new MysterDataOutputStream(client.getOutputStream());
                output.writeInt(StreamConstants.DIRECTORY_LIST_SECTION_NUMBER);
                output.flush();
                assertEquals(1, input.readUnsignedByte());
                output.writeType(type);
                output.flush();
                assertEquals(0, input.readInt());
                output.writeInt(StreamConstants.DISCONNECT_SECTION_NUMBER);
                output.flush();
                assertEquals(1, input.readUnsignedByte());
            }
            anonymous.get(3, TimeUnit.SECONDS);
        }
    }

    @Test
    void sendsMultipleDownloadBlocksAndPromotesTheQueuedTlsConnection() throws Exception {
        MysterType type = new MysterType(new byte[16]);
        byte[] data = new byte[240_013];
        new Random(7).nextBytes(data);
        var path = Files.write(directory.resolve("example.bin"), data);
        var files = mock(FileTypeListManager.class);
        when(files.getFile(type, "example.bin")).thenReturn(path.toFile());
        var preferences = mock(ServerPreferences.class);
        when(preferences.getDownloadSlots()).thenReturn(1);
        var queue = new ServerQueue(preferences);
        try (var host = new Host(files, queue)) {
            var downloads = new MultiSourceSender(preferences, ignored -> Optional.empty());
            host.sections.put(downloads.getSectionNumber(), downloads);
            var firstWorker = host.accept();
            try (var first = host.connect(true, host.clientIdentity)) {
                beginDownload(first, type, 0, 120_000);
                assertEquals(0, readQueuePosition(first));
                assertBlock(first, data, 0, 120_000);

                var secondWorker = host.accept();
                try (var second = host.connect(true, host.clientIdentity)) {
                    beginDownload(second, type, 32, 128);
                    assertEquals(1, readQueuePosition(second));

                    requestBlock(first, 120_000, data.length - 120_000);
                    assertEquals(0, readQueuePosition(first));
                    assertBlock(first, data, 120_000, data.length - 120_000);
                    requestBlock(first, 0, 0);
                    firstWorker.get(3, TimeUnit.SECONDS);

                    assertEquals(0, readQueuePosition(second));
                    assertBlock(second, data, 32, 128);
                    requestBlock(second, 0, 0);
                    secondWorker.get(3, TimeUnit.SECONDS);
                }
            }
            assertEquals(0, queue.getActiveDownloads());
            assertEquals(0, queue.getQueuedDownloads());
        }
    }

    private static void beginDownload(MysterSocket socket, MysterType type, int offset, int length)
            throws IOException {
        socket.out.writeInt(MultiSourceSender.SECTION_NUMBER);
        socket.out.flush();
        assertEquals(1, socket.in.readUnsignedByte());
        socket.out.writeType(type);
        socket.out.writeUTF("example.bin");
        socket.out.flush();
        assertEquals(1, socket.in.readUnsignedByte());
        requestBlock(socket, offset, length);
    }

    private static void requestBlock(MysterSocket socket, int offset, int length) throws IOException {
        socket.out.writeLong(offset);
        socket.out.writeLong(length);
        socket.out.flush();
    }

    private static int readQueuePosition(MysterSocket socket) throws IOException {
        return socket.in.readMessagePack(4096).getInt(MultiSourceSender.QUEUED_PATH).orElseThrow();
    }

    private static void assertBlock(MysterSocket socket, byte[] expected, int offset, int length)
            throws IOException {
        assertEquals(6669, socket.in.readInt());
        assertEquals('d', socket.in.readUnsignedByte());
        assertEquals(length, socket.in.readLong());
        byte[] received = new byte[length];
        socket.in.readFully(received);
        assertArrayEquals(Arrays.copyOfRange(expected, offset, offset + length), received);
    }

    private static void disconnect(MysterSocket client) throws IOException {
        client.out.writeInt(StreamConstants.DISCONNECT_SECTION_NUMBER);
        client.out.flush();
        assertEquals(1, client.in.readUnsignedByte());
    }

    private final class Host implements AutoCloseable {
        private final Identity clientIdentity = new Identity("client", directory.toFile());
        private final Identity identity = new Identity("host", directory.toFile());
        private final ServerSocketChannel listener = ServerSocketChannel.open();
        private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
        private final Map<Integer, ConnectionSection> sections = new HashMap<>();
        private final AtomicInteger released = new AtomicInteger();
        private final FileTypeListManager files;
        private final TransferQueue transferQueue;
        private final InetSocketAddress address;

        Host() throws IOException {
            this(null);
        }

        Host(FileTypeListManager files) throws IOException {
            this(files, null);
        }

        Host(FileTypeListManager files, TransferQueue transferQueue) throws IOException {
            this.files = files;
            this.transferQueue = transferQueue;
            listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
            address = (InetSocketAddress) listener.getLocalAddress();
        }

        java.security.PublicKey clientKey() {
            return clientIdentity.getMainIdentity().orElseThrow().getPublic();
        }

        Future<?> accept() {
            return workers.submit(() -> {
                Socket socket = listener.accept().socket();
                socket.setSoTimeout(3000);
                new ConnectionRunnable(socket, identity, new ServerEventDispatcher(), transferQueue, files,
                        sections, () -> {
                            released.incrementAndGet();
                        }).run();
                return null;
            });
        }

        MysterSocket connect(boolean encrypted, Identity client) throws IOException {
            MysterSocket connected = encrypted
                    ? TLSSocket.createClientSocket(new MysterAddress(address.getAddress(), address.getPort()),
                            client, Optional.of(identity.getMainIdentity().orElseThrow().getPublic()))
                    : new ChannelMysterSocket(SocketChannel.open(address).socket());
            connected.setSoTimeout(3000);
            return connected;
        }

        SSLSocket connectWithoutCertificate() throws Exception {
            var trusted = KeyStore.getInstance(KeyStore.getDefaultType());
            trusted.load(null);
            trusted.setCertificateEntry("host", identity.getMainIdentityCertificateChain().orElseThrow()[0]);
            var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            trust.init(trusted);
            var ssl = SSLContext.getInstance("TLS");
            ssl.init(new KeyManager[0], trust.getTrustManagers(), null);
            var socket = new Socket(address.getAddress(), address.getPort());
            boolean connected = false;
            try {
                socket.setSoTimeout(3000);
                new DataOutputStream(socket.getOutputStream()).writeInt(StreamConstants.START_TLS_SECTION_NUMBER);
                assertEquals(1, new DataInputStream(socket.getInputStream()).readUnsignedByte());
                var tls = (SSLSocket) ssl.getSocketFactory().createSocket(
                        socket, address.getAddress().getHostAddress(), address.getPort(), true);
                tls.setSoTimeout(3000);
                tls.startHandshake();
                connected = true;
                return tls;
            } finally {
                if (!connected) {
                    socket.close();
                }
            }
        }

        @Override
        public void close() throws IOException {
            listener.close();
            workers.close();
        }
    }
}
