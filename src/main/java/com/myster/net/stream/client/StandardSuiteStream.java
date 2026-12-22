package com.myster.net.stream.client;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;

import com.general.thread.AsyncContextList;
import com.general.thread.PromiseFutureList;
import com.myster.filemanager.FileTypeList;
import com.myster.hash.FileHash;
import com.myster.mml.MessagePak;
import com.myster.net.DisconnectException;
import com.myster.net.MysterAddress;
import com.myster.net.MysterSocket;
import com.myster.net.ServerStatsCard;
import com.myster.net.PublicAddressObservations;
import com.myster.cid.ServerCid;
import com.myster.net.stream.StreamConstants;
import com.myster.net.stream.ThumbnailProtocolUtils;
import com.myster.net.stream.client.msdownload.DownloadInitiator;
import com.myster.net.stream.client.msdownload.MSDownloadLocalQueue;
import com.myster.net.stream.client.msdownload.MSDownloadParams;
import com.myster.search.MysterFileStub;
import com.myster.type.MysterType;

/**
 * Contains many of the more common (simple) stream based connection sections. Most of these
 * connection sections have UDP transaction equivalents.
 */
public class StandardSuiteStream {
    public static List<String> getSearch(MysterSocket socket, MysterType searchType, String searchString)
            throws IOException {
        List<String> searchResults = new ArrayList<>();

        socket.out.writeInt(StreamConstants.SEARCH_SECTION_NUMBER);
        socket.out.flush();

        checkProtocol(socket.in);

        socket.out.writeType(searchType);
        socket.out.writeUTF(searchString);

        for (String temp = socket.in.readUTF(); !temp.equals(""); temp = socket.in.readUTF())
            searchResults.add(temp);

        return searchResults;
    }

    public static List<String> getTopServers(MysterSocket socket, MysterType searchType)
            throws IOException {
        List<String> ipList = new ArrayList<String>();

        socket.out.writeInt(StreamConstants.TOP_TEN_SECTION_NUMBER);
        
        socket.out.flush();
        
        checkProtocol(socket.in);
        
        socket.out.writeType(searchType);

        for (String temp = socket.in.readUTF(); !temp.equals(""); temp = socket.in.readUTF()) {
            ipList.add(temp);
        }

        return ipList;
    }

    public static MysterType[] getTypes(MysterSocket socket) throws IOException {
        socket.out.writeInt(StreamConstants.TYPE_LIST_SECTION_NUMBER);

        socket.out.flush();
        
        checkProtocol(socket.in);

        int numberOfTypes = socket.in.readInt();
        MysterType[] mysterTypes = new MysterType[numberOfTypes];

        for (int i = 0; i < numberOfTypes; i++) {
            mysterTypes[i] = socket.in.readType();
        }

        return mysterTypes;
    }

    
    public static MessagePak getServerStats(MysterSocket socket, PublicAddressObservations observations)
            throws IOException {
        long generation = observations.generation();
        socket.out.writeInt(StreamConstants.SERVER_STATS_SECTION_NUMBER);
        socket.out.flush();

        checkProtocol(socket.in);

        var stats = socket.in.readMessagePack();
        var card = ServerStatsCard.decode(stats, false);
        var key = socket.getAuthenticatedPeerKey();
        if (key.isPresent() && stats.getByteArray(ServerStatsCard.IDENTITY)
                .filter(bytes -> java.util.Arrays.equals(bytes, key.get().getEncoded())).isPresent()) {
            observations.record(generation, card.destination(), PublicAddressObservations.Direction.REPLY,
                    ServerCid.fromPublicKey(key.get()), socket.getInetAddress());
        }
        return stats;
    }

    /**
     * downloadFile downloads a file by starting up a MultiSourceDownload or
     * Regular old style download whichever is appropriate.
     * <p>
     * THIS ROUTINE IS ASYNCHRONOUS!
     * @param downloadQueue 
     */
    public static void downloadFile(MSDownloadParams p, MSDownloadLocalQueue downloadQueue, com.myster.net.client.MysterStream stream) {
        Executors.newVirtualThreadPerTaskExecutor().execute(new DownloadInitiator(p, downloadQueue, stream));
    }

    public static MessagePak getFileStats(MysterAddress ip, MysterFileStub stub) throws IOException {
        try (MysterSocket socket = MysterSocketFactory.makeStreamConnection(ip)) {
            return getFileStats(socket, stub);
        }
    }

    /**
     * Gets the file stats for a particular file on a particular server.
     * Now uses MessagePack instead of MML
     */
    public static MessagePak getFileStats(MysterSocket socket, MysterFileStub stub)
            throws IOException {
        socket.out.writeInt(StreamConstants.FILE_STATS_SECTION_NUMBER);

        checkProtocol(socket.in);

        socket.out.writeType(stub.getType());
        socket.out.writeUTF(stub.getName());

        // Read the MessagePack data length and bytes
        return socket.in.readMessagePack();
    }
    
    /**
     * Blocking thumbnail section on a caller-owned socket; returns null for a thumbnail miss.
     * @see com.myster.net.client.MysterStream#getThumbnail(MysterSocket, MysterType, String, int)
     */
    public static BufferedImage getThumbnail(MysterSocket socket, MysterType type, String filename,
            int size) throws IOException {
        MessagePak request = ThumbnailProtocolUtils.createRequest(type, filename, size);
        socket.out.writeInt(StreamConstants.THUMBNAIL_SECTION_NUMBER);
        socket.out.flush();
        checkProtocol(socket.in);
        socket.out.writeMessagePack(request);
        socket.out.flush();
        return ThumbnailProtocolUtils.readResponse(socket.in, size);
    }

    public static record NamedMetaData(String name, MessagePak pak) {}
    
    public interface FileCallback {
        void file(NamedMetaData f);
        void numberOfFiles(int numberOfFiles);
    }

    public static void getAllFilesAndMetadata(MysterSocket socket,
                                              MysterType type,
                                              FileCallback callback)
            throws IOException {
        socket.out.writeInt(StreamConstants.BATCH_FILE_STATS_SECTION_NUMBER);

        // Send type
        socket.out.writeType(type);
        socket.out.flush();

        // Read protocol check
        checkProtocol(socket.in);

        // Send count
        int maxSize = socket.in.readInt();

        callback.numberOfFiles(maxSize);

        // Read all responses
        for (int i = 0; i < maxSize; i++) {
            if (Thread.currentThread().isInterrupted()) {
                return;
            }
            var name = socket.in.readUTF();
            callback.file(new NamedMetaData(name, socket.in.readMessagePack()));
        }
    }
    

    public static PromiseFutureList<MessagePak> getFileStatsBatch(MysterSocket socket, MysterFileStub[] stubs)
            throws IOException {
        return PromiseFutureList.newPromiseFutureList(l -> {
            Executors.newVirtualThreadPerTaskExecutor().execute(() -> {
                try {
                    // This is a speed hack.
                    int pointer = 0;
                    int current = 0;
                    final int MAX_OUTSTANDING = 30;
                    while (current < stubs.length) { // useful.
                        checkCancelled(l);

                        if (pointer < stubs.length) {
                            MysterFileStub stub = stubs[pointer];
                            socket.out.writeInt(StreamConstants.FILE_STATS_SECTION_NUMBER);

                            socket.out.writeType(stub.getType());
                            socket.out.writeUTF(stub.getName());
                            pointer++;
                        }

                        checkCancelled(l);

                        while (socket.in.available() > 1 
                                || (pointer - current > MAX_OUTSTANDING)
                                || pointer >= stubs.length) {
                            if (pointer - current > MAX_OUTSTANDING) {
                                socket.out.flush();
                            }
                            

                            byte errorByte = socket.in.readByte();
                            if (errorByte != 1) {
                                throw new DisconnectException("Reply for server gave error while getting file stats in a batch. Error type "
                                        + errorByte);
                            }

                            checkCancelled(l);

                            l.addResult(socket.in.readMessagePack());

                            current++;

                            if (current >= stubs.length) {
                                break;
                            }
                        }
                    }
                } catch (Exception ex) {
                    l.setException(ex);
                }

                l.done();
            });
        });
    }

    private static void checkCancelled(AsyncContextList<MessagePak> l) throws DisconnectException {
        if (l.isCancelled()) {
            throw new DisconnectException();
        }
    }

    public static String getFileFromHash(MysterAddress ip, MysterType type, FileHash hash)
            throws IOException {
        return getFileFromHash(ip, type, new FileHash[] { hash });
    }

    public static String getFileFromHash(MysterAddress ip, MysterType type, FileHash[] hashes)
            throws IOException {
        MysterSocket socket = null;
        try {
            socket = MysterSocketFactory.makeStreamConnection(ip);
            return getFileFromHash(socket, type, hashes);
        } finally {
            disconnectWithoutException(socket);
        }
    }

    public static String getFileFromHash(MysterSocket socket, MysterType type, FileHash hash)
            throws IOException {
        return getFileFromHash(socket, type, new FileHash[] { hash });
    }

    // Returns "" if file is not found or name of file if file is found.
    public static String getFileFromHash(MysterSocket socket, MysterType type, FileHash[] hashes)
            throws IOException {
        socket.out.writeInt(StreamConstants.FILE_BY_HASH_SECTION_NUMBER);

        checkProtocol(socket.in);

        socket.out.writeType(type);

        for (int i = 0; i < hashes.length; i++) {
            socket.out.writeUTF(hashes[i].getHashName());

            socket.out.writeShort(hashes[i].getHashLength());

            byte[] byteArray = hashes[i].getBytes();

            socket.out.write(byteArray, 0, byteArray.length);
        }

        socket.out.writeUTF("");

        return FileTypeList.mergePunctuation(socket.in.readUTF());
    }

    public static void checkProtocol(MysterDataInputStream in) throws IOException,
            UnknownProtocolException { // this should have its own exception
        // type
        int err = in.read();

        if (err == -1)
            throw new IOException("Server disconnected");

        if (err != 1) {
            throw new UnknownProtocolException(err, "Protocol is not understood. (none 1 response)");
        }
    }

    public static void disconnect(MysterSocket socket) throws IOException {
        socket.out.writeInt(StreamConstants.DISCONNECT_SECTION_NUMBER);
        socket.in.read();

        try {
            socket.close();
        } catch (Exception _) {
            // nothing
        }
    }

    public static String[] getFileList(MysterSocket socket, MysterType type) throws IOException {
        socket.out.writeInt(StreamConstants.DIRECTORY_LIST_SECTION_NUMBER);
        checkProtocol(socket.in);

        socket.out.writeType(type);

        String[] fileList = new String[socket.in.readInt()];
        for (int i = 0; i < fileList.length; i++) {
            fileList[i] = socket.in.readUTF();
        }
        return fileList;
    }

    public static void disconnectWithoutException(MysterSocket socket) {
        try {
            socket.out.writeInt(StreamConstants.DISCONNECT_SECTION_NUMBER);
            socket.in.read();
        } catch (Exception _) {
            // nothing
        }

        try {
            socket.close();
        } catch (Exception _) {
            // nothing
        }
    }

    public static boolean ping(MysterSocket socket) {
        try {
            socket.out.writeInt(StreamConstants.PING_SECTION_NUMBER);
            return socket.in.read() == 1;
        } catch (Exception _) {
            return false;
        }
    }
}
