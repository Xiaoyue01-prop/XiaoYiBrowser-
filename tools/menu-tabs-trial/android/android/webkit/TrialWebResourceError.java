package android.webkit;

/** The platform's error constructor is package-private. */
public final class TrialWebResourceError extends WebResourceError {
    private final int code;
    private final CharSequence description;

    public TrialWebResourceError(int code, CharSequence description) {
        this.code = code;
        this.description = description;
    }

    @Override public int getErrorCode() { return code; }
    @Override public CharSequence getDescription() { return description; }
}
