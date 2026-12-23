package miniredis;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * The RESP wire format, so redis-cli can connect. Plain text lines also work,
 * which makes testing with netcat easy.
 */
final class Protocol {
    private static final int MAX_ARGUMENTS = 1024;
    private static final int MAX_LINE_BYTES = 64 * 1024;
    private static final int MAX_VALUE_BYTES = 1024 * 1024;

    /** The client sent something that is not valid RESP, so the connection must close. */
    static final class ProtocolException extends IOException {
        ProtocolException(String message) {
            super(message);
        }
    }

    private Protocol() {}

    /** Reads one command. Returns null when the client disconnects, or an empty list for a blank line. */
    static List<String> readCommand(InputStream in) throws IOException {
        String line = readLine(in);
        if (line == null) return null;
        if (!line.startsWith("*")) {
            return line.isBlank() ? List.of() : List.of(line.trim().split("\\s+"));
        }
        int count = parseLength(line, MAX_ARGUMENTS);
        List<String> args = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            String header = readLine(in);
            if (header == null) throw new EOFException();
            if (!header.startsWith("$")) throw new ProtocolException("expected '$'");
            int length = parseLength(header, MAX_VALUE_BYTES);
            byte[] data = in.readNBytes(length);
            if (data.length < length) throw new EOFException();
            if (in.read() != '\r' || in.read() != '\n') throw new ProtocolException("expected line end");
            args.add(new String(data, StandardCharsets.UTF_8));
        }
        return args;
    }

    static void writeStatus(OutputStream out, String text) throws IOException {
        out.write(("+" + text + "\r\n").getBytes(StandardCharsets.UTF_8));
    }

    static void writeError(OutputStream out, String text) throws IOException {
        out.write(("-ERR " + text.replaceAll("[\\r\\n]", " ") + "\r\n").getBytes(StandardCharsets.UTF_8));
    }

    static void writeNumber(OutputStream out, long number) throws IOException {
        out.write((":" + number + "\r\n").getBytes(StandardCharsets.UTF_8));
    }

    /** A null value is sent as the RESP "nil" reply. */
    static void writeValue(OutputStream out, String value) throws IOException {
        if (value == null) {
            out.write("$-1\r\n".getBytes(StandardCharsets.UTF_8));
            return;
        }
        byte[] data = value.getBytes(StandardCharsets.UTF_8);
        out.write(("$" + data.length + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(data);
        out.write('\r');
        out.write('\n');
    }

    private static int parseLength(String line, int max) throws ProtocolException {
        try {
            int length = Integer.parseInt(line.substring(1));
            if (length >= 0 && length <= max) return length;
        } catch (NumberFormatException ignored) {
            // Reported below.
        }
        throw new ProtocolException("invalid length");
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        for (int b = in.read(); b != '\n'; b = in.read()) {
            if (b == -1) {
                if (line.size() == 0) return null;
                throw new EOFException();
            }
            if (line.size() >= MAX_LINE_BYTES) throw new ProtocolException("line too long");
            line.write(b);
        }
        String text = line.toString(StandardCharsets.UTF_8);
        return text.endsWith("\r") ? text.substring(0, text.length() - 1) : text;
    }
}
