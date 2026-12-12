package efira.mlog;

import com.efira.app.modem.asn1.MessageFact;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.IllegalFormatException;
import java.util.Locale;
import java.util.Properties;

/**
 * A message's facts in the app's own English: «5G icon», «Handover → B7 · PCI 245». The app writes them from its string
 * resources (ui/modem/SignallingFacts.kt, FactKind → R.string.fact_*); build.sh takes the same pairs and the same
 * texts from there into facts.properties, so the page says what the phone says.
 */
final class Facts {
    private static final Properties TEXTS = new Properties();

    static {
        try (InputStream in = Facts.class.getResourceAsStream("/facts.properties")) {
            if (in != null) TEXTS.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (IOException ignored) {
            // Without the texts a fact reads as its kind's name.
        }
    }

    private Facts() {
    }

    static String text(MessageFact fact) {
        String kind = fact.getKind().name();
        String template = TEXTS.getProperty(kind);
        if (template == null) return kind;
        try {
            return String.format(Locale.ROOT, template, (Object[]) fact.getArgs());
        } catch (IllegalFormatException wrong) {
            return kind;
        }
    }

    /** The fact's colour on the page: g good, b bad, w a limit or a detour, p plain information. */
    static String tone(MessageFact fact) {
        return switch (fact.getKind().getTone()) {
            case GOOD -> "g";
            case BAD -> "b";
            case WARN -> "w";
            case PLAIN -> "p";
        };
    }
}
