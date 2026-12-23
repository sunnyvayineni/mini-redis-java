package miniredis;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

class HashTableTest {
    @Test
    void handlesKeysWithTheSameHash() {
        assertEquals("Aa".hashCode(), "BB".hashCode());
        HashTable<String, Integer> table = new HashTable<>();
        table.put("Aa", 1);
        table.put("BB", 2);
        assertEquals(1, table.get("Aa"));
        assertEquals(1, table.remove("Aa"));
        assertNull(table.get("Aa"));
        assertEquals(2, table.get("BB"));
    }

    @Test
    void matchesJavaHashMapOverRandomOperations() {
        HashTable<Integer, Integer> table = new HashTable<>();
        Map<Integer, Integer> expected = new HashMap<>();
        Random random = new Random(42);
        for (int i = 0; i < 200_000; i++) {
            int key = random.nextInt(20_000) - 10_000;
            if (random.nextInt(3) == 0) assertEquals(expected.remove(key), table.remove(key));
            else assertEquals(expected.put(key, i), table.put(key, i));
            assertEquals(expected.size(), table.size());
        }
        expected.forEach((key, value) -> assertEquals(value, table.get(key)));
        assertEquals(expected.size(), table.values().size());
    }
}
