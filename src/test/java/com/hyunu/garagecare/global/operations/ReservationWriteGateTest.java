package com.hyunu.garagecare.global.operations;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ReservationWriteGateTest {
    @TempDir Path directory;

    @Test
    void closeRejectsNewWorkAndRemainsClosedOnRestart() throws IOException {
        Files.createFile(directory.resolve("drain.lock"));
        Path state = directory.resolve("state");
        Files.writeString(state, "OPEN\n");
        ReservationWriteGate gate = new ReservationWriteGate(directory);
        assertTrue(gate.enter());
        assertTrue(gate.enter());
        Files.writeString(state, "CLOSED\n");
        assertFalse(gate.enter());
        gate.leave();
        assertFalse(gate.enter());
        gate.leave();
        assertFalse(new ReservationWriteGate(directory).enter());
        Files.writeString(state, "OPEN\n");
        assertTrue(gate.enter());
        gate.leave();
    }

    @Test
    void invalidOrMissingStateNeverAdmitsAWrite() throws IOException {
        Files.createFile(directory.resolve("drain.lock"));
        ReservationWriteGate gate = new ReservationWriteGate(directory);
        assertThrows(IOException.class, gate::enter);
        Files.writeString(directory.resolve("state"), "UNKNOWN\n");
        assertFalse(gate.enter());
    }
}
