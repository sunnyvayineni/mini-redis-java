package miniredis;

import java.io.IOException;
import java.io.OutputStream;
import java.util.List;
import java.util.Locale;

/** Turns a parsed command into a Store call and writes the reply. */
final class CommandHandler {
    private static final class UsageException extends RuntimeException {
        UsageException(String message) {
            super(message);
        }
    }

    private final Store store;

    CommandHandler(Store store) {
        this.store = store;
    }

    void handle(List<String> args, OutputStream out) throws IOException {
        try {
            run(args, out);
        } catch (UsageException e) {
            Protocol.writeError(out, e.getMessage());
        } catch (NumberFormatException | ArithmeticException e) {
            Protocol.writeError(out, "value is not an integer or out of range");
        }
    }

    private void run(List<String> args, OutputStream out) throws IOException {
        String command = args.get(0).toUpperCase(Locale.ROOT);
        switch (command) {
            case "PING" -> Protocol.writeStatus(out, "PONG");
            case "GET" -> {
                requireCount(args, 2);
                Protocol.writeValue(out, store.get(args.get(1)));
            }
            case "SET" -> {
                store.set(argument(args, 1), argument(args, 2), parseSetTtl(args));
                Protocol.writeStatus(out, "OK");
            }
            case "DEL" -> {
                argument(args, 1);
                int deleted = 0;
                for (String key : args.subList(1, args.size())) if (store.delete(key)) deleted++;
                Protocol.writeNumber(out, deleted);
            }
            case "INCR" -> {
                requireCount(args, 2);
                Protocol.writeNumber(out, store.increment(args.get(1), 1));
            }
            case "INCRBY" -> {
                requireCount(args, 3);
                Protocol.writeNumber(out, store.increment(args.get(1), Long.parseLong(args.get(2))));
            }
            case "EXPIRE" -> {
                requireCount(args, 3);
                Protocol.writeNumber(out, store.expire(args.get(1), secondsToMillis(args.get(2))) ? 1 : 0);
            }
            case "TTL" -> {
                requireCount(args, 2);
                long millis = store.ttl(args.get(1));
                Protocol.writeNumber(out, millis < 0 ? millis : (millis + 999) / 1000);
            }
            case "DBSIZE" -> Protocol.writeNumber(out, store.size());
            default -> throw new UsageException("unknown command '" + args.get(0) + "'");
        }
    }

    /** SET key value [EX seconds | PX milliseconds]. Returns 0 when no limit is given. */
    private static long parseSetTtl(List<String> args) {
        if (args.size() == 3) return 0;
        requireCount(args, 5);
        long ttl = switch (args.get(3).toUpperCase(Locale.ROOT)) {
            case "EX" -> secondsToMillis(args.get(4));
            case "PX" -> Long.parseLong(args.get(4));
            default -> throw new UsageException("syntax error");
        };
        if (ttl <= 0) throw new UsageException("expiry must be positive");
        return ttl;
    }

    private static long secondsToMillis(String seconds) {
        return Math.multiplyExact(Long.parseLong(seconds), 1000L);
    }

    private static String argument(List<String> args, int i) {
        if (i >= args.size()) throw new UsageException("wrong number of arguments");
        return args.get(i);
    }

    private static void requireCount(List<String> args, int count) {
        if (args.size() != count) throw new UsageException("wrong number of arguments");
    }
}
