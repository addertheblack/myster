package com.myster.bandwidth;

import java.io.IOException;
import java.io.OutputStream;
import java.util.Objects;

public class ThrottledOutputStream extends OutputStream {
    OutputStream out;

    public ThrottledOutputStream(OutputStream out) {
        this.out = out;
    }

    public void write(int b) throws IOException {
        BandwidthManager.requestBytesOutgoing(1) ;

        out.write(b);
    }

    public void write(byte b[]) throws IOException {
        write(b, 0, b.length);
    }

    public void write(byte b[], int off, int len) throws IOException {
        Objects.checkFromIndexSize(off, len, b.length);
        if (len > 0) {
            out.write(b, off, len);
            BandwidthManager.requestBytesOutgoing(len);
        }
    }

    public void flush() throws IOException {
        out.flush();
    }

    public void close() throws IOException {
        out.close();
    }
}
