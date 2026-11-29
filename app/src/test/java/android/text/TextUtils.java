package android.text;

/**
 * Plain-JVM stand-in for the two TextUtils methods ExoPlayer's track selection calls, so its real
 * adaptive selection can run in unit tests (android.jar only has stubs that throw).
 */
public final class TextUtils {
    private TextUtils() {
    }

    public static boolean isEmpty(final CharSequence text) {
        return text == null || text.length() == 0;
    }

    public static boolean equals(final CharSequence a, final CharSequence b) {
        if (a == b) {
            return true;
        }
        return a != null && b != null && a.toString().contentEquals(b);
    }
}
