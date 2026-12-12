package efira.mlog;

import com.efira.app.modem.asn1.MessageDecoder;
import com.efira.app.modem.log.ModemSession;
import com.efira.app.modem.log.SessionView;
import com.efira.app.modem.qc.L3Message;
import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.GZIPOutputStream;
import kotlin.Unit;
import org.json.JSONObject;

/**
 * One log read by the app's own code, in a process of its own: {@code java … efira.mlog.Worker <log>}. The service
 * starts one per log being looked at and asks it things over stdin / stdout; a log made to hang the decoder or eat
 * the memory takes only its worker down (the service kills it past its time, the JVM's -Xmx caps it).
 *
 * <p>Out: a frame per answer — {@code OK <length>\n} and that many bytes of gzipped JSON, or {@code ERR <reason>\n}.
 * The first frame is the log read in ({@link Export#summary}) or why it could not be. In, a line a question:
 * {@code m <n>} — the message in row n ({@link Export#message}); {@code s} — the charts' numbers and the places
 * ({@link Export#series}); {@code a <ms>} — the "Modem" page at that moment ({@link Export#moment}), {@code a <ms> <slot>}
 * with the other pages of that SIM. The end of stdin
 * ends the worker.
 */
public final class Worker {
    private Worker() {
    }

    public static void main(String[] args) throws IOException {
        OutputStream frames = new BufferedOutputStream(new FileOutputStream(FileDescriptor.out), 1 << 16);
        // Whatever the app's code prints goes to the journal, not into the frames.
        System.setOut(System.err);
        MessageDecoder decoder = new MessageDecoder(Worker::asset);
        ModemSession session;
        List<L3Message> messages;
        try {
            session = ModemSession.Companion.load(new File(args[0]), decoder, null, progress -> Unit.INSTANCE);
            SessionView all = session.latest();
            messages = Export.messages(all);
            if (session.getFirstAt() == 0L && messages.isEmpty()) {
                error(frames, "empty log");
                System.exit(2);
                return;
            }
            ok(frames, Export.summary(session, all, messages));
        } catch (Throwable failed) {
            error(frames, reason(failed));
            System.exit(2);
            return;
        }
        BufferedReader questions = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.US_ASCII));
        String line;
        while ((line = questions.readLine()) != null) {
            try {
                if (line.equals("s")) {
                    ok(frames, Export.series(session));
                } else if (line.startsWith("a ")) {
                    // «a <ms>», or «a <ms> <slot>» with the other pages of the SIM in that slot.
                    String[] parts = line.substring(2).trim().split(" ");
                    int slot = parts.length > 1 ? Integer.parseInt(parts[1]) : -1;
                    ok(frames, Export.moment(session, Long.parseLong(parts[0]), slot));
                } else if (line.startsWith("m ")) {
                    int row = Integer.parseInt(line.substring(2).trim());
                    if (row < 0 || row >= messages.size()) {
                        error(frames, "no such message");
                    } else {
                        ok(frames, Export.message(messages.get(row), decoder));
                    }
                } else {
                    error(frames, "unknown question");
                }
            } catch (Throwable failed) {
                error(frames, reason(failed));
            }
        }
        System.exit(0);
    }

    static InputStream asset(String name) {
        InputStream in = Worker.class.getResourceAsStream("/" + name);
        if (in == null) throw new IllegalStateException("missing " + name);
        return in;
    }

    private static void ok(OutputStream frames, JSONObject answer) throws IOException {
        ByteArrayOutputStream packed = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(packed, 1 << 16)) {
            gzip.write(answer.toString().getBytes(StandardCharsets.UTF_8));
        }
        frames.write(("OK " + packed.size() + "\n").getBytes(StandardCharsets.US_ASCII));
        packed.writeTo(frames);
        frames.flush();
    }

    private static void error(OutputStream frames, String reason) throws IOException {
        frames.write(("ERR " + reason.replaceAll("[^\\x20-\\x7E]", "?") + "\n").getBytes(StandardCharsets.US_ASCII));
        frames.flush();
    }

    /** What the page may be told of a failure: its kind and the app's own words, no paths. */
    private static String reason(Throwable failed) {
        String name = failed.getClass().getSimpleName();
        if (failed instanceof OutOfMemoryError) return "too big to read";
        if (failed instanceof StackOverflowError) return "broken log";
        String message = failed.getMessage();
        if (message == null || message.contains("/")) return name;
        return name + ": " + (message.length() > 120 ? message.substring(0, 120) : message);
    }
}
