/* 

 Title:         Myster Open Source
 Author:        Andrew Trumper
 Description:	Generic Myster Code
 
 This code is under GPL

 Copyright Andrew Trumper 2000-2001
 */

package com.myster.net.server;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.channels.ServerSocketChannel;
import java.net.Socket;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.logging.Logger;

import com.general.util.Timer;

/**
 * Accepts TCP connections in blocking mode and passes their channel-backed Socket
 * views to the connection dispatcher. Replacing the listener leaves accepted connections open.
 */
public class Operator implements Runnable {
    private static final Logger log = Logger.getLogger(Operator.class.getName());
    
    private final Consumer<Socket> socketConsumer;
    private final int port;

    private ServerSocketChannel serverSocketChannel;
    private Timer timer;
    private long timerGeneration;
    private volatile boolean endFlag = false;

    private final Optional<InetAddress> bindAddress;

    protected Operator(Consumer<Socket> socketConsumer, int port, Optional<InetAddress> bindAddress) {
        this.bindAddress = bindAddress;
        this.socketConsumer = socketConsumer;
        this.port = port;
    }

    /**
     * Signals this operator to stop accepting new connections.
     * The server socket is closed which causes the accept() call to throw an
     * IOException, breaking out of the accept loop. Existing connections that
     * were already accepted continue to be processed - they are not affected.
     * <p>
     * This method is idempotent - calling it multiple times has no additional effect.
     */
    public synchronized void flagToEnd() {
        endFlag = true;
        cancelTimer();
        closeListener();
        notifyAll();
    }

    @Override
    public void run() {
        Thread.currentThread().setName("Operator Thread port: " + port);
        try {
            while (!endFlag) {
                ServerSocketChannel acceptor;
                try {
                    acceptor = getServerSocketChannel();
                } catch (IOException e) {
                    waitForRetry(10_000);
                    continue;
                }

                if (acceptor == null) {
                    break;
                }

                Socket socket = null;
                try {
                    socket = acceptor.accept().socket();
                    socket.setSoTimeout(120_000);
                    socketConsumer.accept(socket);
                    socket = null; // The worker owns the accepted connection.
                    resetSocketTimer();
                } catch (IOException e) {
                    if (acceptor.isOpen() && !endFlag) {
                        waitForRetry(100);
                    }
                } finally {
                    if (socket != null) {
                        try {
                            socket.close();
                        } catch (IOException e) {
                            log.fine("Could not close unassigned socket: " + e.getMessage());
                        }
                    }
                }
            }
        } finally {
            flagToEnd();
            log.fine("Operator on port " + port + " stopped");
        }
    }

    private synchronized ServerSocketChannel getServerSocketChannel() throws IOException {
        if (endFlag) {
            return null;
        }

        if (serverSocketChannel == null || !serverSocketChannel.isOpen()) {
            var candidate = ServerSocketChannel.open();
            try {
                candidate.bind(new InetSocketAddress(bindAddress.orElse(null), port), 512);
            } catch (IOException | RuntimeException e) {
                try {
                    candidate.close();
                } catch (IOException closeFailure) {
                    e.addSuppressed(closeFailure);
                }
                throw e;
            }
            serverSocketChannel = candidate;
            resetSocketTimer();
        }

        return serverSocketChannel;
    }

    private synchronized void waitForRetry(long millis) {
        if (endFlag) {
            return;
        }
        try {
            wait(millis); // spurious wakes don't matter
        } catch (InterruptedException e) {
            // n one is supposed to interrupt this thread. This
            // is defensive
            Thread.currentThread().interrupt();
            flagToEnd();
        }
    }

    private void closeListener() {
        if (serverSocketChannel == null) {
            return;
        }
        try {
            serverSocketChannel.close();
        } catch (IOException e) {
            log.fine("Could not close listener: " + e.getMessage());
        } finally {
            serverSocketChannel = null;
        }
    }

    private void cancelTimer() {
        timerGeneration++;
        if (timer != null) {
            timer.cancelTimer();
            timer = null;
        }
    }

    /** Requests replacement of the listening channel after ten minutes without an accept. */
    public synchronized void resetSocketTimer() {
        cancelTimer();
        if (endFlag) {
            return;
        }
        long generation = timerGeneration;
        timer = new Timer(() -> {
            synchronized (Operator.this) {
                if (!endFlag && generation == timerGeneration) {
                    closeListener();
                }
            }
        }, 10 * 60 * 1000);
    }

    public int getPort() {
        return port;
    }
}