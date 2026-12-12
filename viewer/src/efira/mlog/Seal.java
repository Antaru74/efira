package efira.mlog;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * A log as it lies on the disk: sealed by its password. The key is PBKDF2-HMAC-SHA256 of the password with a salt of
 * the log's own (600 000 rounds, OWASP's figure for it), the log AES-256-GCM under it, the link's id bound in as the
 * associated data (a box moved under another id does not open). The password is kept nowhere: without it the box is
 * noise, and a wrong one fails the tag.
 *
 * <pre>"EFM1" · rounds (u32) · salt (16) · nonce (12) · the log and the tag (16)</pre>
 */
final class Seal {
    private static final byte[] MAGIC = "EFM1".getBytes(StandardCharsets.US_ASCII);
    static final int ROUNDS = 600_000;
    private static final int SALT = 16;
    private static final int NONCE = 12;
    private static final int TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();

    /** The password does not open the box (or the box is not one). */
    static final class Wrong extends Exception {
        Wrong() {
            super("wrong password");
        }
    }

    private Seal() {
    }

    static byte[] close(String password, byte[] plain, String id) throws GeneralSecurityException {
        byte[] salt = new byte[SALT];
        byte[] nonce = new byte[NONCE];
        RANDOM.nextBytes(salt);
        RANDOM.nextBytes(nonce);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key(password, salt, ROUNDS), new GCMParameterSpec(TAG_BITS, nonce));
        cipher.updateAAD(aad(id));
        byte[] sealed = cipher.doFinal(plain);
        return ByteBuffer.allocate(MAGIC.length + 4 + SALT + NONCE + sealed.length)
                .put(MAGIC).putInt(ROUNDS).put(salt).put(nonce).put(sealed).array();
    }

    static byte[] open(String password, byte[] box, String id) throws Wrong, GeneralSecurityException {
        if (box.length < MAGIC.length + 4 + SALT + NONCE + TAG_BITS / 8 || !Arrays.equals(Arrays.copyOf(box, MAGIC.length), MAGIC)) {
            throw new Wrong();
        }
        ByteBuffer in = ByteBuffer.wrap(box, MAGIC.length, box.length - MAGIC.length);
        int rounds = in.getInt();
        // A box of this service has its own count; a strange one is not worked on (a huge count would burn the CPU).
        if (rounds < 100_000 || rounds > 5_000_000) throw new Wrong();
        byte[] salt = new byte[SALT];
        byte[] nonce = new byte[NONCE];
        in.get(salt).get(nonce);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(password, salt, rounds), new GCMParameterSpec(TAG_BITS, nonce));
        cipher.updateAAD(aad(id));
        try {
            return cipher.doFinal(box, in.position(), in.remaining());
        } catch (AEADBadTagException wrong) {
            throw new Wrong();
        }
    }

    private static SecretKeySpec key(String password, byte[] salt, int rounds) throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, rounds, 256);
        try {
            byte[] key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            return new SecretKeySpec(key, "AES");
        } finally {
            spec.clearPassword();
        }
    }

    private static byte[] aad(String id) {
        return ("efira-mlog:" + id).getBytes(StandardCharsets.US_ASCII);
    }
}
