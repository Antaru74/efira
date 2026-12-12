package efira.mlog;

import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;

/**
 * Wrong passwords to the links, kept on the disk so that a restart forgets none of them ({@code guard.json} beside the
 * links). Two counts:
 *
 * <ul>
 *   <li>a link's: {@link #PER_LINK} wrong ones in {@link #WINDOW_MS} lock it for {@link #WINDOW_MS}, whoever tries —
 *       many addresses at once get no further than one;</li>
 *   <li>an address's: {@link #PER_ADDRESS} wrong ones in {@link #WINDOW_MS}, to any links, lock it out for longer each
 *       time — 15 minutes, then an hour, then a day — until a day has gone by since its last lock ended.</li>
 * </ul>
 *
 * An address is kept only as a hash with a secret of this server's own ({@code guard.secret}, made once), never as
 * itself.
 */
final class Guard {
    static final int PER_LINK = 20;
    static final int PER_ADDRESS = 10;
    static final long WINDOW_MS = 15 * 60_000L;
    /** An address's locks one after another; past the last, the last again. */
    static final long[] ADDRESS_LOCKS = { 15 * 60_000L, 60 * 60_000L, 24 * 60 * 60_000L };
    /** An address's locks are forgotten this long after the last one ended. */
    static final long FORGET_MS = 24 * 60 * 60_000L;

    /** A count of wrong passwords: in the window from [since], locked until [until], an address's locks so far [level]. */
    private static final class Count {
        int wrong;
        long since;
        long until;
        int level;

        JSONObject json() {
            return new JSONObject().put("w", wrong).put("s", since).put("u", until).put("l", level);
        }

        static Count of(JSONObject json) {
            Count c = new Count();
            c.wrong = json.optInt("w");
            c.since = json.optLong("s");
            c.until = json.optLong("u");
            c.level = json.optInt("l");
            return c;
        }
    }

    /** A lock found: how long it has still to go, and whether it is the address's (else the link's). */
    record Locked(long leftMs, boolean address) {}

    private final Path file;
    private final byte[] secret;
    private final Map<String, Count> links = new HashMap<>();
    private final Map<String, Count> addresses = new HashMap<>();

    Guard(Path root) throws IOException {
        this.file = root.resolve("guard.json");
        Path secretFile = root.resolve("guard.secret");
        if (!Files.exists(secretFile)) {
            Path made;
            try {
                made = Files.createTempFile(root, "guard", ".tmp", PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
            } catch (UnsupportedOperationException noPosix) {
                made = Files.createTempFile(root, "guard", ".tmp");   // Windows: the folder is the OS account's own
            }
            Files.writeString(made, Workers.random(32), StandardCharsets.US_ASCII);
            Files.move(made, secretFile, StandardCopyOption.ATOMIC_MOVE);
        }
        secret = Files.readAllBytes(secretFile);
        if (Files.exists(file)) {
            try {
                JSONObject saved = new JSONObject(Files.readString(file, StandardCharsets.UTF_8));
                read(saved.optJSONObject("links"), links);
                read(saved.optJSONObject("addresses"), addresses);
            } catch (RuntimeException broken) {
                System.out.println("guard.json unreadable, starting afresh: " + broken.getMessage());
            }
        }
    }

    private static void read(JSONObject json, Map<String, Count> into) {
        if (json == null) return;
        for (String key : json.keySet()) {
            JSONObject one = json.optJSONObject(key);
            if (one != null) into.put(key, Count.of(one));
        }
    }

    /** The address as kept: a hash with this server's secret. */
    String key(String address) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(secret);
            return HexFormat.of().formatHex(digest.digest((address == null ? "-" : address).getBytes(StandardCharsets.UTF_8))).substring(0, 24);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** The lock in the way of [address] opening [id] now; null when there is none. The address's first. */
    synchronized Locked locked(String id, String address) {
        long now = System.currentTimeMillis();
        Count a = addresses.get(key(address));
        if (a != null && now < a.until) return new Locked(a.until - now, true);
        Count l = links.get(id);
        if (l != null && now < l.until) return new Locked(l.until - now, false);
        return null;
    }

    /** One more wrong password from [address] to [id]; the counts after it, [link's, address's]. */
    synchronized int[] wrong(String id, String address) throws IOException {
        long now = System.currentTimeMillis();
        Count l = links.computeIfAbsent(id, k -> new Count());
        if (now - l.since > WINDOW_MS) {
            l.wrong = 0;
            l.since = now;
        }
        int linkCount = ++l.wrong;
        if (l.wrong >= PER_LINK) {
            l.until = now + WINDOW_MS;
            l.wrong = 0;
            l.since = now;
        }
        Count a = addresses.computeIfAbsent(key(address), k -> new Count());
        // A day gone by since its last lock ended: its locks are forgotten, the next one is the shortest again.
        if (a.until > 0 && now - a.until > FORGET_MS) a.level = 0;
        if (now - a.since > WINDOW_MS) {
            a.wrong = 0;
            a.since = now;
        }
        int addressCount = ++a.wrong;
        if (a.wrong >= PER_ADDRESS) {
            a.until = now + ADDRESS_LOCKS[Math.min(a.level, ADDRESS_LOCKS.length - 1)];
            a.level++;
            a.wrong = 0;
            a.since = now;
        }
        save();
        return new int[] { linkCount, addressCount };
    }

    /** The right password from [address]: its count of wrong ones starts again (its locks so far stay). */
    synchronized void right(String address) throws IOException {
        Count a = addresses.get(key(address));
        if (a != null && a.wrong > 0) {
            a.wrong = 0;
            save();
        }
    }

    /** The counts that hold nothing any more (no lock, no recent wrong one, no lock to remember) let go. */
    synchronized void sweep() throws IOException {
        long now = System.currentTimeMillis();
        boolean gone = links.values().removeIf(c -> now >= c.until && now - c.since > WINDOW_MS);
        gone |= addresses.values().removeIf(c -> now >= c.until && now - c.since > WINDOW_MS && (c.until == 0 || now - c.until > FORGET_MS));
        if (gone) save();
    }

    private void save() throws IOException {
        JSONObject json = new JSONObject();
        JSONObject l = new JSONObject();
        links.forEach((k, c) -> l.put(k, c.json()));
        JSONObject a = new JSONObject();
        addresses.forEach((k, c) -> a.put(k, c.json()));
        json.put("links", l).put("addresses", a);
        Path made = file.resolveSibling("guard.json.tmp");
        Files.writeString(made, json.toString(), StandardCharsets.UTF_8);
        Files.move(made, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    /** «15 min», «1 h», «24 h»: how long a lock still has. */
    static String left(long ms) {
        long minutes = Math.max(1, (ms + 59_999) / 60_000);
        return minutes < 120 ? minutes + " min" : (minutes + 59) / 60 + " h";
    }
}
