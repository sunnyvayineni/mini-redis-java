# Study guide

Goal: rebuild each class from memory and explain it aloud. Keep this file off GitHub.

## Rebuild plan

For each class: read it, close it, write it again, then run its tests.

| Days | Class | Be able to explain |
| --- | --- | --- |
| 1-3 | `HashTable` | collisions, resizing, why capacity is a power of two |
| 4-5 | `LruList`, `Node` | why a doubly linked list, what the sentinels save |
| 6-8 | `ExpiryHeap` | sift up, sift down, why nodes store their index |
| 9-11 | `Store` | which race conditions the lock prevents |
| 12-14 | `WriteLog` | how a half-written record is detected |
| 15-17 | `Protocol`, `Server` | sockets, thread pools, what happens to client 201 |
| 18-21 | Your own extension | see below |

## Interview questions

1. **Why is `get` O(1) on average but O(n) at worst?** Keys usually spread across buckets. If they all collide, it walks one long chain.
2. **Why does an LRU cache need two structures?** The hash table finds a key fast. The list knows the order. Neither does both in O(1).
3. **Why not use a read-write lock?** GET updates the LRU order, so it needs exclusive access.
4. **Why must INCR hold the lock for the whole operation?** Two threads could both read 5 and both write 6, losing one update.
5. **Why remove a node from the heap before changing its expiry?** Changing the sort key in place breaks the heap order.
6. **Why a heap for expiry?** The next key to expire is always on top, so there is no need to scan every key.
7. **What if the server dies halfway through a write?** The length or checksum will not match, so recovery cuts off that last record.
8. **What data can you lose?** Nothing acknowledged in a process crash. About a second of writes in a power cut.
9. **What is the bottleneck?** Measure before you answer. Candidates are the single lock, the log write and network calls.
10. **How would you scale it?** Split keys across several stores, each with its own lock. LRU then becomes per shard.

## Extend it yourself

Do at least one without AI. This is the part that is most clearly yours.

- **Easy:** `EXISTS` and `PERSIST` commands, with tests
- **Medium:** 16 shards with a lock each, then compare benchmark results
- **Hard:** compact the log while the server is running
