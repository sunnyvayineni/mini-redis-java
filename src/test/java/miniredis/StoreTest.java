package miniredis;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StoreTest {
    @TempDir
    Path dir;
    private final AtomicLong now = new AtomicLong(1_000); // fake clock, so no test has to sleep

    private Store memoryStore(int maxKeys) {
        return new Store(maxKeys, now::get);
    }

    private Store diskStore(int maxKeys) throws IOException {
        return new Store(maxKeys, now::get, dir.resolve("test.log"));
    }

    @Test
    void evictsTheLeastRecentlyUsedKey() {
        Store store = memoryStore(2);
        store.set("a", "1", 0);
        store.set("b", "2", 0);
        store.get("a");
        store.set("c", "3", 0);
        assertNull(store.get("b"));
        assertEquals("1", store.get("a"));
        assertEquals("3", store.get("c"));
    }

    @Test
    void evictsExpiredKeysBeforeLiveOnes() {
        Store store = memoryStore(2);
        store.set("live", "1", 0);
        store.set("dead", "2", 10);
        now.addAndGet(10);
        store.set("new", "3", 0);
        assertEquals("1", store.get("live"));
    }

    @Test
    void expiresKeysOnTime() {
        Store store = memoryStore(10);
        store.set("k", "v", 100);
        now.addAndGet(99);
        assertEquals("v", store.get("k"));
        assertEquals(1, store.ttl("k"));
        now.addAndGet(1);
        assertNull(store.get("k"));
        assertEquals(-2, store.ttl("k"));
    }

    @Test
    void plainSetClearsAnOldExpiry() {
        Store store = memoryStore(10);
        store.set("k", "old", 100);
        store.set("k", "new", 0);
        now.addAndGet(1_000);
        assertEquals("new", store.get("k"));
        assertEquals(-1, store.ttl("k"));
    }

    @Test
    void backgroundCleanupRemovesUnreadKeys() {
        Store store = memoryStore(10);
        store.set("a", "1", 50);
        store.set("b", "2", 500);
        now.addAndGet(50);
        assertEquals(1, store.removeExpired());
        assertEquals(1, store.size());
    }

    @Test
    void parallelIncrementsLoseNothing() throws Exception {
        Store store = memoryStore(10);
        ExecutorService pool = Executors.newFixedThreadPool(16);
        List<Future<?>> tasks = new ArrayList<>();
        for (int t = 0; t < 16; t++) {
            tasks.add(pool.submit(() -> {
                for (int i = 0; i < 10_000; i++) store.increment("counter", 1);
            }));
        }
        for (Future<?> task : tasks) task.get();
        pool.shutdown();
        assertEquals("160000", store.get("counter"));
    }

    @Test
    void recoversDataAfterRestart() throws IOException {
        try (Store store = diskStore(10)) {
            store.set("name", "శ్రీవత్సవ", 0);
            store.set("gone", "x", 0);
            store.delete("gone");
            store.increment("visits", 5);
            store.set("short", "x", 100);
            store.set("extended", "x", 100);
            store.expire("extended", 10_000);
        }
        now.addAndGet(200);
        try (Store store = diskStore(10)) {
            assertEquals("శ్రీవత్సవ", store.get("name"));
            assertEquals("5", store.get("visits"));
            assertNull(store.get("gone"));
            assertNull(store.get("short"));
            assertEquals("x", store.get("extended"));
            assertEquals(3, store.size());
        }
    }

    @Test
    void keepsEvictedKeysOutAfterRestart() throws IOException {
        try (Store store = diskStore(2)) {
            store.set("a", "1", 0);
            store.set("b", "2", 0);
            store.get("a");
            store.set("c", "3", 0);
        }
        try (Store store = diskStore(2)) {
            assertEquals("1", store.get("a"));
            assertNull(store.get("b"));
            assertEquals("3", store.get("c"));
        }
    }

    @Test
    void survivesACrashInTheMiddleOfAWrite() throws IOException {
        Path log = dir.resolve("test.log");
        long firstRecord;
        try (Store store = diskStore(10)) {
            store.set("safe", "1", 0);
            firstRecord = Files.size(log);
            store.set("torn", "2", 0);
        }
        byte[] full = Files.readAllBytes(log);
        for (int cut = (int) firstRecord; cut < full.length; cut++) {
            Files.write(log, java.util.Arrays.copyOf(full, cut));
            try (Store store = diskStore(10)) {
                assertEquals("1", store.get("safe"));
                assertNull(store.get("torn"));
                store.set("after", "3", 0);
            }
            try (Store store = diskStore(10)) {
                assertEquals("3", store.get("after"));
            }
        }
    }

    @Test
    void ignoresACorruptedTail() throws IOException {
        Path log = dir.resolve("test.log");
        try (Store store = diskStore(10)) {
            store.set("safe", "1", 0);
        }
        Files.write(log, "garbage-garbage".getBytes(), StandardOpenOption.APPEND);
        try (Store store = diskStore(10)) {
            assertEquals("1", store.get("safe"));
            assertEquals(1, store.size());
        }
    }
}
