package com.hyunu.garagecare.global.operations;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

final class ReservationWriteGate {
    private final Path directory;
    private int active;
    private FileChannel channel;
    private FileLock shared;

    ReservationWriteGate(Path directory) {
        this.directory = directory;
    }

    synchronized boolean enter() throws IOException {
        if (active == 0) {
            channel = FileChannel.open(directory.resolve("drain.lock"), StandardOpenOption.READ);
            try {
                shared = channel.tryLock(0, Long.MAX_VALUE, true);
            } catch (IOException | RuntimeException e) {
                closeLock();
                throw e;
            }
        }
        try {
            if (shared == null || !"OPEN\n".equals(Files.readString(directory.resolve("state")))) {
                return false;
            }
            active++;
            return true;
        } finally {
            if (active == 0) {
                closeLock();
            }
        }
    }

    synchronized void leave() throws IOException {
        if (--active == 0) {
            closeLock();
        }
    }

    private void closeLock() throws IOException {
        try {
            channel.close(); // Closing the channel releases its operating-system lock.
        } finally {
            channel = null;
            shared = null;
        }
    }
}
