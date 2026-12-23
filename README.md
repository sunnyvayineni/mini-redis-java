# mini-redis-java

An in-memory key-value store in plain Java 17, with no runtime dependencies. It speaks the Redis protocol (RESP), so `redis-cli` can connect to it.

## Features

- Hash table with chaining and resizing
- LRU eviction when the store is full
- Key expiry using an indexed min-heap
- Crash recovery from a checksummed append-only log
- Up to 200 clients at once, one pooled thread each

## Run

```
mvn test
mvn package -DskipTests
java -cp target/classes miniredis.Server
```

Optional arguments: `Server [port] [maxKeys] [logFile]`. Defaults: `6380 100000 data.log`.

In a second terminal:

```
redis-cli -p 6380
> SET city Vijayawada EX 60
OK
> GET city
"Vijayawada"
```

Without `redis-cli`, run `nc localhost 6380` and type the same commands.

## Commands

| Command | Reply |
| --- | --- |
| `PING` | `PONG` |
| `SET key value [EX seconds \| PX milliseconds]` | `OK` |
| `GET key` | value, or nil |
| `DEL key [key ...]` | number of keys deleted |
| `INCR key`, `INCRBY key n` | new number |
| `EXPIRE key seconds` | 1, or 0 if the key is missing |
| `TTL key` | seconds left, -1 for no expiry, -2 if missing |
| `DBSIZE` | number of keys |

## Design

```
client -> Server (thread pool) -> Protocol -> CommandHandler -> Store (one lock)
                                                                  |-- HashTable   find a key
                                                                  |-- LruList     choose what to evict
                                                                  |-- ExpiryHeap  find what expires next
                                                                  `-- WriteLog    recover after a crash
```

| Operation | Time |
| --- | --- |
| GET, or SET without expiry | O(1) average |
| Set or remove an expiry | O(log n) |
| Evict one key | O(1), plus O(log n) if it has an expiry |

**One lock, not a read-write lock.** Every GET moves a key to the front of the LRU list, so reads also write.

**Threads, not an event loop.** One thread per client is simpler to follow, but does not scale to thousands of clients.

**Disk sync once a second.** Each write goes to the operating system before the client gets a reply, so it survives a process crash. A power cut can lose about the last second of writes.

## Benchmark

Start the server, then run `java -cp target/classes miniredis.Benchmark 6380 50 20000`.

50 clients, 1 million requests, 80% GET and 20% SET, client and server on the same 2-core Linux machine:

| Throughput | p50 latency | p99 latency |
| --- | --- | --- |
| about 95,000 requests/second | 0.43 ms | 2.65 ms |

## Limitations

- Text values only, up to 1 MB each.
- The log is compacted only at startup, so it grows while the server runs.
- If the disk fills up during a write, records written after that point may not be recovered.
- No password or encryption, so the server accepts connections only from the same computer.
