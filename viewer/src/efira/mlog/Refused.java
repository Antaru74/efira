package efira.mlog;

/** A request turned away: the status and what the page or the app is told. */
final class Refused extends Exception {
    final int status;
    final String reason;

    Refused(int status, String reason) {
        super(reason, null, false, false);
        this.status = status;
        this.reason = reason;
    }
}
