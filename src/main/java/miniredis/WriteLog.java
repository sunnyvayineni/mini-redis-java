package miniredis;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.zip.CRC32;

/**
 * Append-only file. Each record is [length][CRC32][payload].
 * A crash can leave a half-written last record: replay detects it and cuts it off.
 */
final class WriteLog implements Closeable {
    private static final byte SET = 1;
    private static final byte DELETE = 2;
    private static final int HEADER_BYTES = 8;
    private static final int MAX_RECORD_BYTES = 16 * 1024 * 1024;

    interface Visitor {
        void onSet(String key, String value, long expireAt);

        void onDelete(String key);
    }

    private final Path path;
    private FileChannel channel;

    WriteLog(Path path) throws IOException {
        this.path = path;
        this.channel = openForAppend();
    }

    void replay(Visitor visitor) throws IOException {
        long validBytes = 0;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(path)))) {
            while (true) {
                int length = in.readInt();
                int expectedCrc = in.readInt();
                if (length <= 0 || length > MAX_RECORD_BYTES) break;
                byte[] payload = in.readNBytes(length);
                if (payload.length < length || crc(payload) != expectedCrc) break;
                apply(payload, visitor);
                validBytes += HEADER_BYTES + length;
            }
        } catch (EOFException endOfLog) {
            // Normal end of file, or a header that was only partly written.
        }
        if (channel.size() > validBytes) {
            System.err.printf("Log damaged after byte %d: dropping %d bytes%n",
                    validBytes, channel.size() - validBytes);
            channel.truncate(validBytes);
        }
    }

    void appendSet(Node node) {
        write(channel, setRecord(node));
    }

    void appendDelete(String key) {
        write(channel, record(DELETE, key, "", Node.NO_EXPIRY));
    }

    /** Forces written data from the OS cache to the disk. */
    void sync() {
        try {
            channel.force(false);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Replaces the log with one record per live key. Nodes come in least recently used first. */
    void compact(List<Node> nodes) throws IOException {
        Path temp = path.resolveSibling(path.getFileName() + ".tmp");
        try (FileChannel out = FileChannel.open(temp, StandardOpenOption.CREATE,
                StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
            for (Node node : nodes) write(out, setRecord(node));
            out.force(true);
        }
        channel.close();
        Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        channel = openForAppend();
    }

    @Override
    public void close() throws IOException {
        if (!channel.isOpen()) return;
        channel.force(true);
        channel.close();
    }

    private FileChannel openForAppend() throws IOException {
        return FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND);
    }

    private static ByteBuffer setRecord(Node node) {
        return record(SET, node.key, node.value, node.expireAt);
    }

    private static ByteBuffer record(byte type, String key, String value, long expireAt) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeByte(type);
            out.writeLong(expireAt);
            writeText(out, key);
            writeText(out, value);
            byte[] payload = bytes.toByteArray();
            return ByteBuffer.allocate(HEADER_BYTES + payload.length)
                    .putInt(payload.length).putInt(crc(payload)).put(payload).flip();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void apply(byte[] payload, Visitor visitor) {
        ByteBuffer in = ByteBuffer.wrap(payload);
        byte type = in.get();
        long expireAt = in.getLong();
        String key = readText(in);
        String value = readText(in);
        if (type == SET) visitor.onSet(key, value, expireAt);
        else if (type == DELETE) visitor.onDelete(key);
        else throw new IllegalStateException("Unknown record type " + type);
    }

    private static void writeText(DataOutputStream out, String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    private static String readText(ByteBuffer in) {
        byte[] bytes = new byte[in.getInt()];
        in.get(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static void write(FileChannel out, ByteBuffer data) {
        try {
            while (data.hasRemaining()) out.write(data);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static int crc(byte[] data) {
        CRC32 crc = new CRC32();
        crc.update(data);
        return (int) crc.getValue();
    }
}
