package me.stella.common.logging.session;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class SessionLogManagerTest {

    @TempDir
    Path dir;

    private static String id(int n) {
        return String.format("2020-01-01T00-00-%02dZ_%06x", n, n);
    }

    private Path fakeSession(Path sessions, String name, int bytes) throws Exception {
        Path session = Files.createDirectories(sessions.resolve(name));
        Files.write(session.resolve("telemetry.jsonl"), new byte[bytes]);
        return session;
    }

    private static List<String> names(Path sessions) throws Exception {
        try (Stream<Path> children = Files.list(sessions)) {
            return children.map(p -> p.getFileName().toString()).sorted().toList();
        }
    }

    @Test
    void writesSessionStartAndEndBeforeWritersClose() throws Exception {
        SessionLogManager manager = new SessionLogManager(dir, "BUKKIT", "1.2.3", "java=21 jfr=true");
        Path sessionDir = manager.sessionDirectory();
        assertEquals(dir.resolve("sessions").resolve(manager.session().sessionId()), sessionDir);
        manager.close();
        manager.close();

        List<String> lines = Files.readAllLines(sessionDir.resolve("metadata.jsonl"));
        assertEquals(2, lines.size());
        Map<String, Object> start = StrictJson.parseObject(lines.get(0));
        assertEquals("session_start", start.get("type"));
        assertEquals(manager.session().sessionId(), start.get("sessionId"));
        assertEquals("BUKKIT", start.get("platform"));
        assertEquals("1.2.3", start.get("version"));
        assertEquals("java=21 jfr=true", start.get("capabilities"));
        Map<String, Object> end = StrictJson.parseObject(lines.get(1));
        assertEquals("session_end", end.get("type"));
        assertEquals("shutdown", end.get("reason"));
        assertFalse(Files.exists(sessionDir.resolve("telemetry.jsonl")));
        assertTrue(Files.exists(sessionDir.resolve("diagnostics.jsonl")));
    }

    @Test
    void retentionKeepsNewestSessionsAndTheCurrentOne() throws Exception {
        Path sessions = Files.createDirectories(dir.resolve("sessions"));
        for (int i = 0; i < 25; i++) {
            fakeSession(sessions, id(i), 10);
        }
        Files.createDirectories(sessions.resolve("not-a-session"));
        Files.writeString(sessions.resolve("notes.txt"), "keep");

        SessionLogManager manager = new SessionLogManager(dir, "BUKKIT", "v", "c");
        String current = manager.session().sessionId();
        manager.close();

        List<String> remaining = names(sessions);
        long sessionDirs = remaining.stream().filter(n -> n.matches("\\d{4}-.*Z_[0-9a-f]{6}")).count();
        assertEquals(20, sessionDirs);
        assertTrue(remaining.contains(current));
        assertTrue(remaining.contains("not-a-session"));
        assertTrue(remaining.contains("notes.txt"));
        assertFalse(remaining.contains(id(0)));
        assertTrue(remaining.contains(id(24)));
    }

    @Test
    void sizeCapPrunesOldestAndSparesCurrent() throws Exception {
        Path sessions = Files.createDirectories(dir.resolve("sessions"));
        for (int i = 0; i < 5; i++) {
            fakeSession(sessions, id(i), 1000);
        }
        String current = id(3);
        SessionLogManager.prune(sessions, current, 20, 2500);

        // oldest removed until total <= 2500; id(3) is spared even though it is older than id(4)
        assertEquals(List.of(id(3), id(4)), names(sessions));
    }

    @Test
    void pruneNeverFollowsSymlinks() throws Exception {
        Path sessions = Files.createDirectories(dir.resolve("sessions"));
        Path outside = Files.createDirectories(dir.resolve("outside"));
        Files.writeString(outside.resolve("precious.txt"), "data");
        Path link = sessions.resolve(id(0));
        try {
            Files.createSymbolicLink(link, outside);
        } catch (Exception | Error e) {
            org.junit.jupiter.api.Assumptions.abort("symlinks unavailable: " + e);
        }
        fakeSession(sessions, id(1), 10);
        SessionLogManager.prune(sessions, id(1), 1, Long.MAX_VALUE);

        assertTrue(Files.exists(outside.resolve("precious.txt")));
        assertTrue(Files.exists(link), "symlinked entries are not sessions and are left alone");
    }
}
