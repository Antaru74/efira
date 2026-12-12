package efira.mlog;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.json.JSONObject;

/**
 * The sealed logs on the disk: {@code <store>/<first 2 of the id>/<id>.box} (the log under its password, {@link Seal})
 * and {@code <id>.json} beside it — only what the service needs without the password: when the link was made and
 * when it goes, how long the log is, the hash of the key that deletes it. Nothing of the log itself.
 */
final class Store {
    private static final String B62 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";
    private static final SecureRandom RANDOM = new SecureRandom();

    /** What is kept of a link beside its box. */
    record Meta(String id, long created, long expires, long size, String keyHash) {
        boolean gone(long now) {
            return now >= expires;
        }
    }

    private final Path root;
    private final AtomicLong bytes = new AtomicLong();

    Store(Path root) throws IOException {
        this.root = root;
        Files.createDirectories(root);
        long total = 0;
        try (DirectoryStream<Path> parts = Files.newDirectoryStream(root, Files::isDirectory)) {
            for (Path part : parts) {
                try (DirectoryStream<Path> boxes = Files.newDirectoryStream(part, "*.box")) {
                    for (Path box : boxes) total += Files.size(box);
                }
            }
        }
        bytes.set(total);
    }

    long bytes() {
        return bytes.get();
    }

    /** A new id no link has: 10 of base62, ~8·10^17, picked at random (a counter would let the links be walked). */
    String freshId() {
        while (true) {
            StringBuilder id = new StringBuilder(10);
            for (int i = 0; i < 10; i++) id.append(B62.charAt(RANDOM.nextInt(B62.length())));
            String made = id.toString();
            if (!Files.exists(boxPath(made)) && !Files.exists(metaPath(made))) return made;
        }
    }

    void put(Meta meta, byte[] box) throws IOException {
        Path dir = root.resolve(meta.id().substring(0, 2));
        Files.createDirectories(dir);
        write(boxPath(meta.id()), box);
        JSONObject json = new JSONObject()
                .put("created", meta.created()).put("expires", meta.expires()).put("size", meta.size()).put("key", meta.keyHash());
        write(metaPath(meta.id()), json.toString().getBytes(StandardCharsets.UTF_8));
        bytes.addAndGet(box.length);
    }

    /** The link's meta; null when there is none or it is past its time (then it goes now). */
    Meta meta(String id) {
        try {
            JSONObject json = new JSONObject(Files.readString(metaPath(id), StandardCharsets.UTF_8));
            Meta meta = new Meta(id, json.getLong("created"), json.getLong("expires"), json.getLong("size"), json.getString("key"));
            if (meta.gone(System.currentTimeMillis())) {
                delete(id);
                return null;
            }
            return meta;
        } catch (NoSuchFileException none) {
            return null;
        } catch (IOException | RuntimeException broken) {
            System.out.println("meta " + id + " unreadable: " + broken.getClass().getSimpleName());
            return null;
        }
    }

    byte[] read(String id) throws IOException {
        return Files.readAllBytes(boxPath(id));
    }

    void delete(String id) {
        try {
            long size = Files.exists(boxPath(id)) ? Files.size(boxPath(id)) : 0;
            boolean was = Files.deleteIfExists(boxPath(id));
            Files.deleteIfExists(metaPath(id));
            if (was) bytes.addAndGet(-size);
        } catch (IOException failed) {
            System.out.println("delete " + id + " failed: " + failed.getMessage());
        }
    }

    /** Every link past its time goes (the boxes are never read again, the password or not): their ids. */
    List<String> sweep() {
        List<String> swept = new ArrayList<>();
        long now = System.currentTimeMillis();
        try (DirectoryStream<Path> parts = Files.newDirectoryStream(root, Files::isDirectory)) {
            for (Path part : parts) {
                try (DirectoryStream<Path> metas = Files.newDirectoryStream(part, "*.json")) {
                    for (Path file : metas) {
                        String name = file.getFileName().toString();
                        String id = name.substring(0, name.length() - ".json".length());
                        try {
                            JSONObject json = new JSONObject(Files.readString(file, StandardCharsets.UTF_8));
                            if (now >= json.getLong("expires")) {
                                delete(id);
                                swept.add(id);
                            }
                        } catch (IOException | RuntimeException broken) {
                            System.out.println("sweep: " + name + " unreadable");
                        }
                    }
                }
            }
        } catch (IOException failed) {
            System.out.println("sweep failed: " + failed.getMessage());
        }
        return swept;
    }

    private Path boxPath(String id) {
        return root.resolve(id.substring(0, 2)).resolve(id + ".box");
    }

    private Path metaPath(String id) {
        return root.resolve(id.substring(0, 2)).resolve(id + ".json");
    }

    private static void write(Path target, byte[] content) throws IOException {
        Path temp = target.resolveSibling(target.getFileName() + ".tmp");
        Files.write(temp, content);
        try {
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException plain) {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
